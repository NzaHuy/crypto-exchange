package com.cryptoexchange.trading.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.cryptoexchange.common.command.CancelOrderCommand;
import com.cryptoexchange.common.command.PlaceOrderCommand;
import com.cryptoexchange.common.constant.KafkaTopicConstants;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.event.OrderCancelledEvent;
import com.cryptoexchange.common.event.OrderExpiredEvent;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.trading.AbstractTradingIT;
import com.cryptoexchange.trading.engine.EngineLifecycleState;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

@DirtiesContext
class MatchingEngineConsumerIT extends AbstractTradingIT {

    private static final Symbol SYMBOL = Symbol.of("BTC_USDT");
    private static final int PARTITION_COUNT = 6;
    private static final DockerImageName KAFKA_IMAGE = DockerImageName.parse("apache/kafka:3.8.0");

    @TempDir static Path snapshotTempDir;

    private static KafkaContainer kafkaContainer;

    @Autowired private KafkaTemplate<String, Object> kafkaTemplate;

    @Autowired private OrderCommandConsumer consumer;

    @Autowired private KafkaListenerEndpointRegistry listenerEndpointRegistry;

    @Autowired private ObjectMapper objectMapper;

    @DynamicPropertySource
    static void configureKafkaProperties(DynamicPropertyRegistry registry) {
        synchronized (MatchingEngineConsumerIT.class) {
            if (kafkaContainer == null || !kafkaContainer.isRunning()) {
                kafkaContainer = new KafkaContainer(KAFKA_IMAGE);
                kafkaContainer.start();
                createTopics(kafkaContainer.getBootstrapServers());
            }
        }
        registry.add("spring.kafka.bootstrap-servers", kafkaContainer::getBootstrapServers);
        registry.add("trading.snapshot.directory", () -> snapshotTempDir.toString());
        registry.add("trading.outbox.enabled", () -> "false");
    }

    private static void createTopics(String bootstrapServers) {
        try (AdminClient admin =
                AdminClient.create(
                        Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers))) {
            admin.createTopics(
                            List.of(
                                    new NewTopic(
                                            KafkaTopicConstants.ORDER_COMMANDS,
                                            PARTITION_COUNT,
                                            (short) 1),
                                    new NewTopic(
                                            KafkaTopicConstants.ORDER_EVENTS,
                                            PARTITION_COUNT,
                                            (short) 1),
                                    new NewTopic(
                                            KafkaTopicConstants.TRADES,
                                            PARTITION_COUNT,
                                            (short) 1)))
                    .all()
                    .get(15, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to create test Kafka topics", e);
        }
    }

    @AfterAll
    static void stopKafka() {
        if (kafkaContainer != null) {
            kafkaContainer.stop();
        }
    }

    @Test
    @DisplayName(
            "end-to-end: 6-partition consumer group matching-engine produces accepted, trade, rejected, expired, and cancelled events keyed by symbol")
    void endToEndOrderCommandsProduceExpectedEvents() throws Exception {
        // Verify consumer group ID and 1-consumer-per-partition concurrency (6)
        MessageListenerContainer container =
                listenerEndpointRegistry.getListenerContainers().stream()
                        .filter(listener -> "matching-engine".equals(listener.getGroupId()))
                        .findFirst()
                        .orElseThrow();
        assertThat(container.getGroupId()).isEqualTo("matching-engine");
        assertThat(container).isInstanceOf(ConcurrentMessageListenerContainer.class);
        ConcurrentMessageListenerContainer<?, ?> concurrentContainer =
                (ConcurrentMessageListenerContainer<?, ?>) container;
        assertThat(concurrentContainer.getConcurrency()).isEqualTo(PARTITION_COUNT);

        // Wait until the consumer group rebalance finishes across all 6 threads (one partition
        // per child container) and each thread has completed its initial poll so commands are not
        // sent before a rebalance seeks back to offset 0 and replays them silently in RECOVERY.
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(
                        () -> {
                            assertThat(concurrentContainer.getContainers())
                                    .hasSize(PARTITION_COUNT)
                                    .allSatisfy(
                                            child -> {
                                                assertThat(child.getAssignedPartitions())
                                                        .hasSize(1);
                                                assertThat(hasCompletedInitialFetch(child))
                                                        .isTrue();
                                            });
                            assertThat(consumer.getState()).isEqualTo(EngineLifecycleState.ACTIVE);
                        });

        try (KafkaConsumer<String, String> orderEventsConsumer =
                        createStringConsumer("it-order-events");
                KafkaConsumer<String, String> tradesConsumer = createStringConsumer("it-trades")) {
            orderEventsConsumer.subscribe(
                    Collections.singletonList(KafkaTopicConstants.ORDER_EVENTS));
            tradesConsumer.subscribe(Collections.singletonList(KafkaTopicConstants.TRADES));
            awaitAssignment(orderEventsConsumer, PARTITION_COUNT);
            awaitAssignment(tradesConsumer, PARTITION_COUNT);

            Instant t0 = Instant.parse("2026-02-01T00:00:00Z");

            // 1. Place resting SELL limit -> ORDER_ACCEPTED
            UUID sellOrderId = UUID.randomUUID();
            UUID sellerId = UUID.randomUUID();
            kafkaTemplate
                    .send(
                            KafkaTopicConstants.ORDER_COMMANDS,
                            SYMBOL.value(),
                            new PlaceOrderCommand(
                                    UUID.randomUUID(),
                                    t0,
                                    "trace-sell",
                                    sellOrderId,
                                    sellerId,
                                    "cli-sell",
                                    SYMBOL,
                                    OrderSide.SELL,
                                    OrderType.LIMIT,
                                    new BigDecimal("50000.00000000"),
                                    new BigDecimal("2.00000000"),
                                    TimeInForce.GTC,
                                    null))
                    .get(10, TimeUnit.SECONDS);

            // 2. Place crossing BUY limit -> TRADE_EXECUTED (with trace-buy)
            UUID buyOrderId = UUID.randomUUID();
            UUID buyerId = UUID.randomUUID();
            kafkaTemplate
                    .send(
                            KafkaTopicConstants.ORDER_COMMANDS,
                            SYMBOL.value(),
                            new PlaceOrderCommand(
                                    UUID.randomUUID(),
                                    t0.plusSeconds(1),
                                    "trace-buy",
                                    buyOrderId,
                                    buyerId,
                                    "cli-buy",
                                    SYMBOL,
                                    OrderSide.BUY,
                                    OrderType.LIMIT,
                                    new BigDecimal("50000.00000000"),
                                    new BigDecimal("1.00000000"),
                                    TimeInForce.GTC,
                                    null))
                    .get(10, TimeUnit.SECONDS);

            // 3. Place FOK with insufficient liquidity -> ORDER_REJECTED
            UUID fokOrderId = UUID.randomUUID();
            kafkaTemplate
                    .send(
                            KafkaTopicConstants.ORDER_COMMANDS,
                            SYMBOL.value(),
                            new PlaceOrderCommand(
                                    UUID.randomUUID(),
                                    t0.plusSeconds(2),
                                    "trace-fok",
                                    fokOrderId,
                                    buyerId,
                                    "cli-fok",
                                    SYMBOL,
                                    OrderSide.BUY,
                                    OrderType.LIMIT,
                                    new BigDecimal("50000.00000000"),
                                    new BigDecimal("2.00000000"),
                                    TimeInForce.FOK,
                                    null))
                    .get(10, TimeUnit.SECONDS);

            // 4. Place IOC that fills partially -> ORDER_EXPIRED
            UUID iocOrderId = UUID.randomUUID();
            kafkaTemplate
                    .send(
                            KafkaTopicConstants.ORDER_COMMANDS,
                            SYMBOL.value(),
                            new PlaceOrderCommand(
                                    UUID.randomUUID(),
                                    t0.plusSeconds(3),
                                    "trace-ioc",
                                    iocOrderId,
                                    buyerId,
                                    "cli-ioc",
                                    SYMBOL,
                                    OrderSide.BUY,
                                    OrderType.LIMIT,
                                    new BigDecimal("50000.00000000"),
                                    new BigDecimal("2.00000000"),
                                    TimeInForce.IOC,
                                    null))
                    .get(10, TimeUnit.SECONDS);

            // 5. Place resting BUY then wrong-user CANCEL (ignored) then valid CANCEL ->
            // ORDER_ACCEPTED + ORDER_CANCELLED
            UUID cancelOrderId = UUID.randomUUID();
            PlaceOrderCommand restingBuyCmd =
                    new PlaceOrderCommand(
                            UUID.randomUUID(),
                            t0.plusSeconds(4),
                            "trace-rest",
                            cancelOrderId,
                            buyerId,
                            "cli-rest",
                            SYMBOL,
                            OrderSide.BUY,
                            OrderType.LIMIT,
                            new BigDecimal("48000.00000000"),
                            new BigDecimal("2.00000000"),
                            TimeInForce.GTC,
                            null);
            // Send via raw JSON StringSerializer (no __TypeId__ header, exact outbox wire format)
            try (KafkaProducer<String, String> rawJsonProducer = createRawJsonProducer()) {
                String rawJson = objectMapper.writeValueAsString(restingBuyCmd);
                rawJsonProducer
                        .send(
                                new ProducerRecord<>(
                                        KafkaTopicConstants.ORDER_COMMANDS,
                                        SYMBOL.value(),
                                        rawJson))
                        .get(10, TimeUnit.SECONDS);
                // Redeliver exact same commandId (at-least-once outbox simulation) -> must be
                // deduplicated
                rawJsonProducer
                        .send(
                                new ProducerRecord<>(
                                        KafkaTopicConstants.ORDER_COMMANDS,
                                        SYMBOL.value(),
                                        rawJson))
                        .get(10, TimeUnit.SECONDS);
            }
            // Wrong user cancel must be ignored
            kafkaTemplate
                    .send(
                            KafkaTopicConstants.ORDER_COMMANDS,
                            SYMBOL.value(),
                            new CancelOrderCommand(
                                    UUID.randomUUID(),
                                    t0.plusSeconds(5),
                                    "trace-wrong-cancel",
                                    cancelOrderId,
                                    sellerId,
                                    SYMBOL))
                    .get(10, TimeUnit.SECONDS);
            // Owner cancel must succeed
            kafkaTemplate
                    .send(
                            KafkaTopicConstants.ORDER_COMMANDS,
                            SYMBOL.value(),
                            new CancelOrderCommand(
                                    UUID.randomUUID(),
                                    t0.plusSeconds(6),
                                    "trace-cancel",
                                    cancelOrderId,
                                    buyerId,
                                    SYMBOL))
                    .get(10, TimeUnit.SECONDS);

            // 6. Immediate-trigger STOP_LIMIT (LTP is 50000, stop-buy at 49500 triggers
            // immediately) -> ORDER_REJECTED (does not block partition)
            UUID immediateStopId = UUID.randomUUID();
            kafkaTemplate
                    .send(
                            KafkaTopicConstants.ORDER_COMMANDS,
                            SYMBOL.value(),
                            new PlaceOrderCommand(
                                    UUID.randomUUID(),
                                    t0.plusSeconds(7),
                                    "trace-stop-imm",
                                    immediateStopId,
                                    buyerId,
                                    "cli-stop-imm",
                                    SYMBOL,
                                    OrderSide.BUY,
                                    OrderType.STOP_LIMIT,
                                    new BigDecimal("50500.00000000"),
                                    new BigDecimal("1.00000000"),
                                    TimeInForce.GTC,
                                    new BigDecimal("49500.00000000")))
                    .get(10, TimeUnit.SECONDS);

            // 7. Self-Trade Prevention: same user rests SELL then sends crossing BUY ->
            // ORDER_CANCELLED (SELF_TRADE_PREVENTION) + ORDER_ACCEPTED for BUY
            UUID stpMakerId = UUID.randomUUID();
            UUID stpTakerId = UUID.randomUUID();
            kafkaTemplate
                    .send(
                            KafkaTopicConstants.ORDER_COMMANDS,
                            SYMBOL.value(),
                            new PlaceOrderCommand(
                                    UUID.randomUUID(),
                                    t0.plusSeconds(8),
                                    "trace-stp-maker",
                                    stpMakerId,
                                    buyerId,
                                    "cli-stp-maker",
                                    SYMBOL,
                                    OrderSide.SELL,
                                    OrderType.LIMIT,
                                    new BigDecimal("51000.00000000"),
                                    new BigDecimal("1.00000000"),
                                    TimeInForce.GTC,
                                    null))
                    .get(10, TimeUnit.SECONDS);
            kafkaTemplate
                    .send(
                            KafkaTopicConstants.ORDER_COMMANDS,
                            SYMBOL.value(),
                            new PlaceOrderCommand(
                                    UUID.randomUUID(),
                                    t0.plusSeconds(9),
                                    "trace-stp-taker",
                                    stpTakerId,
                                    buyerId,
                                    "cli-stp-taker",
                                    SYMBOL,
                                    OrderSide.BUY,
                                    OrderType.LIMIT,
                                    new BigDecimal("51000.00000000"),
                                    new BigDecimal("1.00000000"),
                                    TimeInForce.GTC,
                                    null))
                    .get(10, TimeUnit.SECONDS);

            // 8. Second symbol (ETH_USDT) processed concurrently across the 6 partitions
            Symbol ethSymbol = Symbol.of("ETH_USDT");
            UUID ethOrderId = UUID.randomUUID();
            kafkaTemplate
                    .send(
                            KafkaTopicConstants.ORDER_COMMANDS,
                            ethSymbol.value(),
                            new PlaceOrderCommand(
                                    UUID.randomUUID(),
                                    t0.plusSeconds(10),
                                    "trace-eth",
                                    ethOrderId,
                                    buyerId,
                                    "cli-eth",
                                    ethSymbol,
                                    OrderSide.BUY,
                                    OrderType.LIMIT,
                                    new BigDecimal("3000.00000000"),
                                    new BigDecimal("5.00000000"),
                                    TimeInForce.GTC,
                                    null))
                    .get(10, TimeUnit.SECONDS);

            List<ConsumerRecord<String, String>> orderEvents = new ArrayList<>();
            await().atMost(Duration.ofSeconds(30))
                    .untilAsserted(
                            () -> {
                                pollInto(orderEventsConsumer, orderEvents);
                                assertThat(orderEvents)
                                        .anyMatch(
                                                r ->
                                                        SYMBOL.value().equals(r.key())
                                                                && r.value()
                                                                        .contains("ORDER_ACCEPTED")
                                                                && r.value()
                                                                        .contains(
                                                                                sellOrderId
                                                                                        .toString()));
                                assertThat(orderEvents)
                                        .anyMatch(
                                                r ->
                                                        SYMBOL.value().equals(r.key())
                                                                && r.value()
                                                                        .contains("ORDER_REJECTED")
                                                                && r.value()
                                                                        .contains(
                                                                                fokOrderId
                                                                                        .toString()));
                                assertThat(orderEvents)
                                        .anyMatch(
                                                r ->
                                                        SYMBOL.value().equals(r.key())
                                                                && r.value()
                                                                        .contains("ORDER_EXPIRED")
                                                                && r.value()
                                                                        .contains(
                                                                                iocOrderId
                                                                                        .toString()));
                                assertThat(orderEvents)
                                        .anyMatch(
                                                r ->
                                                        SYMBOL.value().equals(r.key())
                                                                && r.value()
                                                                        .contains("ORDER_CANCELLED")
                                                                && r.value()
                                                                        .contains("USER_REQUESTED")
                                                                && r.value()
                                                                        .contains(
                                                                                cancelOrderId
                                                                                        .toString()));
                                assertThat(orderEvents)
                                        .anyMatch(
                                                r ->
                                                        SYMBOL.value().equals(r.key())
                                                                && r.value()
                                                                        .contains("ORDER_REJECTED")
                                                                && r.value()
                                                                        .contains(
                                                                                immediateStopId
                                                                                        .toString()));
                                assertThat(orderEvents)
                                        .anyMatch(
                                                r ->
                                                        SYMBOL.value().equals(r.key())
                                                                && r.value()
                                                                        .contains("ORDER_CANCELLED")
                                                                && r.value()
                                                                        .contains(
                                                                                "SELF_TRADE_PREVENTION")
                                                                && r.value()
                                                                        .contains(
                                                                                stpMakerId
                                                                                        .toString()));
                                assertThat(orderEvents)
                                        .anyMatch(
                                                r ->
                                                        ethSymbol.value().equals(r.key())
                                                                && r.value()
                                                                        .contains("ORDER_ACCEPTED")
                                                                && r.value()
                                                                        .contains(
                                                                                ethOrderId
                                                                                        .toString()));
                            });

            OrderExpiredEvent expiration =
                    objectMapper.readValue(
                            findEvent(orderEvents, "ORDER_EXPIRED", iocOrderId),
                            OrderExpiredEvent.class);
            assertThat(expiration.filledQuantity()).isEqualByComparingTo(BigDecimal.ONE);
            assertThat(expiration.remainingQuantity()).isEqualByComparingTo(BigDecimal.ONE);
            OrderCancelledEvent cancellation =
                    objectMapper.readValue(
                            findEvent(orderEvents, "ORDER_CANCELLED", cancelOrderId),
                            OrderCancelledEvent.class);
            assertThat(cancellation.filledQuantity()).isZero();

            // Verify duplicate commandId emitted only ONE OrderAcceptedEvent for cancelOrderId
            long acceptedCountForRestedBuy =
                    orderEvents.stream()
                            .filter(
                                    r ->
                                            r.value().contains("ORDER_ACCEPTED")
                                                    && r.value().contains(cancelOrderId.toString()))
                            .count();
            assertThat(acceptedCountForRestedBuy).isEqualTo(1L);

            // Verify immediately-filled taker did NOT emit OrderAcceptedEvent
            assertThat(orderEvents)
                    .noneMatch(
                            r ->
                                    r.value().contains("ORDER_ACCEPTED")
                                            && r.value().contains(buyOrderId.toString()));

            List<ConsumerRecord<String, String>> tradeEvents = new ArrayList<>();
            await().atMost(Duration.ofSeconds(15))
                    .untilAsserted(
                            () -> {
                                pollInto(tradesConsumer, tradeEvents);
                                assertThat(tradeEvents)
                                        .anyMatch(
                                                r ->
                                                        SYMBOL.value().equals(r.key())
                                                                && r.value()
                                                                        .contains("TRADE_EXECUTED")
                                                                && r.value().contains("trace-buy")
                                                                && r.value()
                                                                        .contains(
                                                                                buyOrderId
                                                                                        .toString())
                                                                && r.value()
                                                                        .contains(
                                                                                sellOrderId
                                                                                        .toString()));
                            });
        }
    }

    private static String findEvent(
            List<ConsumerRecord<String, String>> events, String eventType, UUID orderId) {
        return events.stream()
                .map(ConsumerRecord::value)
                .filter(
                        payload ->
                                payload.contains(eventType) && payload.contains(orderId.toString()))
                .findFirst()
                .orElseThrow();
    }

    private static KafkaProducer<String, String> createRawJsonProducer() {
        return new KafkaProducer<>(
                Map.of(
                        ProducerConfig.BOOTSTRAP_SERVERS_CONFIG,
                        kafkaContainer.getBootstrapServers(),
                        ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG,
                        StringSerializer.class,
                        ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG,
                        StringSerializer.class));
    }

    private static KafkaConsumer<String, String> createStringConsumer(String groupPrefix) {
        return new KafkaConsumer<>(
                Map.of(
                        ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                        kafkaContainer.getBootstrapServers(),
                        ConsumerConfig.GROUP_ID_CONFIG,
                        groupPrefix + "-" + UUID.randomUUID(),
                        ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                        "earliest",
                        ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
                        StringDeserializer.class,
                        ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
                        StringDeserializer.class));
    }

    private static void pollInto(
            KafkaConsumer<String, String> consumer, List<ConsumerRecord<String, String>> target) {
        ConsumerRecords<String, String> polled = consumer.poll(Duration.ofMillis(300));
        polled.forEach(target::add);
    }

    private static void awaitAssignment(
            KafkaConsumer<String, String> consumer, int expectedPartitions) {
        await().atMost(Duration.ofSeconds(15))
                .until(
                        () -> {
                            consumer.poll(Duration.ofMillis(100));
                            return consumer.assignment().size() == expectedPartitions;
                        });
    }

    private static boolean hasCompletedInitialFetch(MessageListenerContainer container) {
        return container.metrics().values().stream()
                .flatMap(m -> m.entrySet().stream())
                .anyMatch(
                        entry ->
                                "fetch-total".equals(entry.getKey().name())
                                        && entry.getValue().metricValue() instanceof Number count
                                        && count.doubleValue() >= 1.0);
    }
}
