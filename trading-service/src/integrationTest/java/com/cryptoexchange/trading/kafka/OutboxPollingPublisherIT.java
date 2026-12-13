package com.cryptoexchange.trading.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.cryptoexchange.common.command.OrderCommand;
import com.cryptoexchange.common.command.PlaceOrderCommand;
import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.constant.KafkaTopicConstants;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.trading.AbstractTradingIT;
import com.cryptoexchange.trading.domain.OutboxEvent;
import com.cryptoexchange.trading.domain.OutboxEventStatus;
import com.cryptoexchange.trading.repository.OutboxEventRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.f4b6a3.uuid.UuidCreator;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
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
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

@DirtiesContext
class OutboxPollingPublisherIT extends AbstractTradingIT {

    private static final DockerImageName KAFKA_IMAGE = DockerImageName.parse("apache/kafka:3.8.0");
    private static final String TRACEPARENT =
            "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    private static KafkaContainer kafkaContainer;

    @Autowired private OutboxEventRepository outboxEventRepository;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private ConsumerFactory<String, OrderCommand> orderCommandConsumerFactory;

    @DynamicPropertySource
    static void configureKafkaAndOutbox(DynamicPropertyRegistry registry) {
        synchronized (OutboxPollingPublisherIT.class) {
            if (kafkaContainer == null || !kafkaContainer.isRunning()) {
                kafkaContainer = new KafkaContainer(KAFKA_IMAGE);
                kafkaContainer.start();
                createTopics(kafkaContainer.getBootstrapServers());
            }
        }
        registry.add("spring.kafka.bootstrap-servers", kafkaContainer::getBootstrapServers);
        registry.add("spring.kafka.listener.auto-startup", () -> "false");
        registry.add("trading.outbox.enabled", () -> "true");
        registry.add("trading.outbox.poll-interval-ms", () -> "100");
    }

    @AfterAll
    static void stopKafka() {
        if (kafkaContainer != null && kafkaContainer.isRunning()) {
            kafkaContainer.stop();
        }
    }

    @BeforeEach
    void cleanOutbox() {
        outboxEventRepository.deleteAll();
    }

    @Test
    @DisplayName(
            "Outbox poller relays PENDING event to Kafka with key, headers, raw JSON, and"
                    + " OrderCommand consumer compatibility")
    void publishesOutboxEventToKafkaAndMarksPublished() throws Exception {
        UUID commandId = UuidCreator.getTimeOrderedEpoch();
        UUID orderId = UuidCreator.getTimeOrderedEpoch();
        UUID userId = UuidCreator.getTimeOrderedEpoch();
        Instant now = Instant.now();

        PlaceOrderCommand command =
                new PlaceOrderCommand(
                        commandId,
                        now,
                        "4bf92f3577b34da6a3ce929d0e0e4736",
                        orderId,
                        userId,
                        "outbox-it-order-1",
                        Symbol.of("BTC_USDT"),
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("65000.00"),
                        new BigDecimal("0.25000"),
                        TimeInForce.GTC,
                        null);
        String payload = objectMapper.writeValueAsString(command);

        OutboxEvent saved =
                outboxEventRepository.save(
                        new OutboxEvent(
                                commandId,
                                "ORDER",
                                orderId.toString(),
                                "PLACE_ORDER",
                                KafkaTopicConstants.ORDER_COMMANDS,
                                "BTC_USDT",
                                payload,
                                now,
                                TRACEPARENT));

        await().atMost(Duration.ofSeconds(10))
                .pollInterval(Duration.ofMillis(100))
                .untilAsserted(
                        () -> {
                            OutboxEvent reloaded =
                                    outboxEventRepository.findById(saved.getId()).orElseThrow();
                            assertThat(reloaded.getStatus()).isEqualTo(OutboxEventStatus.PUBLISHED);
                            assertThat(reloaded.getPublishedAt()).isNotNull();
                        });

        // 1. Verify raw Kafka record (key, non-double-encoded JSON, metadata & traceparent headers)
        List<ConsumerRecord<String, String>> rawRecords =
                consumeRawRecords(KafkaTopicConstants.ORDER_COMMANDS, 1);
        ConsumerRecord<String, String> raw =
                rawRecords.stream()
                        .filter(
                                r ->
                                        commandId
                                                .toString()
                                                .equals(
                                                        headerValue(
                                                                r,
                                                                KafkaOutboxSender.HEADER_EVENT_ID)))
                        .findFirst()
                        .orElseThrow();

        assertThat(raw.key()).isEqualTo("BTC_USDT");
        assertThat(raw.value()).startsWith("{");
        assertThat(objectMapper.readTree(raw.value()).get("commandType").asText())
                .isEqualTo("PLACE_ORDER");
        assertThat(headerValue(raw, KafkaOutboxSender.HEADER_EVENT_TYPE)).isEqualTo("PLACE_ORDER");
        assertThat(headerValue(raw, KafkaOutboxSender.HEADER_AGGREGATE_ID))
                .isEqualTo(orderId.toString());
        assertThat(headerValue(raw, HeaderConstants.TRACEPARENT)).isEqualTo(TRACEPARENT);

        // 2. Verify Spring Kafka OrderCommand ConsumerFactory deserializes without __TypeId__
        List<ConsumerRecord<String, OrderCommand>> typedRecords =
                consumeTypedRecords(KafkaTopicConstants.ORDER_COMMANDS, 1);
        OrderCommand deserialized =
                typedRecords.stream()
                        .map(ConsumerRecord::value)
                        .filter(
                                c ->
                                        c instanceof PlaceOrderCommand p
                                                && p.orderId().equals(orderId))
                        .findFirst()
                        .orElseThrow();

        assertThat(deserialized).isInstanceOf(PlaceOrderCommand.class);
        PlaceOrderCommand parsed = (PlaceOrderCommand) deserialized;
        assertThat(parsed.commandId()).isEqualTo(commandId);
        assertThat(parsed.symbol()).isEqualTo(Symbol.of("BTC_USDT"));
        assertThat(parsed.price()).isEqualByComparingTo("65000.00");
        assertThat(parsed.quantity()).isEqualByComparingTo("0.25000");
    }

    @Test
    @DisplayName(
            "Outbox poller preserves chronological order and same partition for events sharing a"
                    + " symbol")
    void publishesEventsForSameSymbolInChronologicalOrder() throws Exception {
        Instant base = Instant.now().minusSeconds(5);
        List<UUID> expectedOrderIds = new ArrayList<>();
        List<UUID> eventIds = new ArrayList<>();

        for (int i = 0; i < 3; i++) {
            UUID commandId = UuidCreator.getTimeOrderedEpoch();
            UUID orderId = UuidCreator.getTimeOrderedEpoch();
            expectedOrderIds.add(orderId);
            eventIds.add(commandId);

            PlaceOrderCommand command =
                    new PlaceOrderCommand(
                            commandId,
                            base.plusMillis(i * 100L),
                            "trace-order-" + i,
                            orderId,
                            UuidCreator.getTimeOrderedEpoch(),
                            "seq-order-" + i,
                            Symbol.of("ETH_USDT"),
                            OrderSide.SELL,
                            OrderType.LIMIT,
                            new BigDecimal("3500.00"),
                            new BigDecimal("1.00000"),
                            TimeInForce.GTC,
                            null);

            outboxEventRepository.save(
                    new OutboxEvent(
                            commandId,
                            "ORDER",
                            orderId.toString(),
                            "PLACE_ORDER",
                            KafkaTopicConstants.ORDER_COMMANDS,
                            "ETH_USDT",
                            objectMapper.writeValueAsString(command),
                            base.plusMillis(i * 100L),
                            null));
        }

        await().atMost(Duration.ofSeconds(10))
                .pollInterval(Duration.ofMillis(100))
                .untilAsserted(
                        () -> {
                            List<OutboxEvent> events = outboxEventRepository.findAllById(eventIds);
                            assertThat(events).hasSize(3);
                            assertThat(events)
                                    .allMatch(e -> e.getStatus() == OutboxEventStatus.PUBLISHED);
                        });

        List<ConsumerRecord<String, String>> ethRecords =
                consumeRawRecords(KafkaTopicConstants.ORDER_COMMANDS, 3).stream()
                        .filter(r -> "ETH_USDT".equals(r.key()))
                        .filter(
                                r ->
                                        expectedOrderIds.stream()
                                                .map(UUID::toString)
                                                .anyMatch(
                                                        id ->
                                                                id.equals(
                                                                        headerValue(
                                                                                r,
                                                                                KafkaOutboxSender
                                                                                        .HEADER_AGGREGATE_ID))))
                        .toList();

        assertThat(ethRecords).hasSize(3);
        assertThat(ethRecords.stream().map(ConsumerRecord::partition).distinct().toList())
                .hasSize(1);
        assertThat(
                        ethRecords.stream()
                                .map(r -> headerValue(r, KafkaOutboxSender.HEADER_AGGREGATE_ID))
                                .toList())
                .containsExactlyElementsOf(expectedOrderIds.stream().map(UUID::toString).toList());
    }

    private List<ConsumerRecord<String, String>> consumeRawRecords(
            String topic, int expectedMinimum) {
        Map<String, Object> props =
                Map.of(
                        ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                        kafkaContainer.getBootstrapServers(),
                        ConsumerConfig.GROUP_ID_CONFIG,
                        "outbox-it-raw-" + UUID.randomUUID(),
                        ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                        "earliest",
                        ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
                        StringDeserializer.class,
                        ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
                        StringDeserializer.class);
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
            return pollRecords(consumer, topic, expectedMinimum);
        }
    }

    private List<ConsumerRecord<String, OrderCommand>> consumeTypedRecords(
            String topic, int expectedMinimum) {
        try (Consumer<String, OrderCommand> consumer =
                orderCommandConsumerFactory.createConsumer(
                        "outbox-it-typed-" + UUID.randomUUID(), "it-client")) {
            return pollRecords(consumer, topic, expectedMinimum);
        }
    }

    private static <V> List<ConsumerRecord<String, V>> pollRecords(
            Consumer<String, V> consumer, String topic, int expectedMinimum) {
        List<ConsumerRecord<String, V>> collected = new ArrayList<>();
        consumer.subscribe(Collections.singletonList(topic));
        long deadline = System.currentTimeMillis() + 10_000L;
        while (collected.size() < expectedMinimum && System.currentTimeMillis() < deadline) {
            ConsumerRecords<String, V> batch = consumer.poll(Duration.ofMillis(200));
            batch.forEach(collected::add);
        }
        return collected;
    }

    private static String headerValue(ConsumerRecord<?, ?> record, String key) {
        Header header = record.headers().lastHeader(key);
        return header != null ? new String(header.value(), StandardCharsets.UTF_8) : null;
    }

    private static void createTopics(String bootstrapServers) {
        Map<String, Object> config =
                Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        try (AdminClient admin = AdminClient.create(config)) {
            admin.createTopics(
                            List.of(new NewTopic(KafkaTopicConstants.ORDER_COMMANDS, 6, (short) 1)))
                    .all()
                    .get(15, TimeUnit.SECONDS);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to create Kafka topics for Outbox IT", ex);
        }
    }
}
