package com.cryptoexchange.trading.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.cryptoexchange.common.command.OrderCommand;
import com.cryptoexchange.common.command.PlaceOrderCommand;
import com.cryptoexchange.common.constant.KafkaTopicConstants;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.trading.AbstractTradingIT;
import com.cryptoexchange.trading.engine.EngineLifecycleState;
import com.cryptoexchange.trading.engine.MatchingEngine;
import com.cryptoexchange.trading.health.EngineReadinessIndicator;
import com.cryptoexchange.trading.metrics.TradingMetrics;
import com.cryptoexchange.trading.repository.TradingPairRepository;
import com.cryptoexchange.trading.snapshot.MatchingEngineSnapshot;
import com.cryptoexchange.trading.snapshot.SnapshotService;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.actuate.health.Status;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.AcknowledgingConsumerAwareMessageListener;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.listener.ConsumerSeekAware;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

@DirtiesContext
class SnapshotRecoveryIT extends AbstractTradingIT {

    private static final Symbol SYMBOL = Symbol.of("BTC_USDT");
    private static final DockerImageName KAFKA_IMAGE = DockerImageName.parse("apache/kafka:3.8.0");

    @TempDir static Path snapshotTempDir;

    private static KafkaContainer kafkaContainer;

    @Autowired private KafkaTemplate<String, Object> kafkaTemplate;

    @Autowired private OrderCommandConsumer consumer;

    @Autowired private SnapshotService snapshotService;

    @Autowired private EngineReadinessIndicator readinessIndicator;

    @Autowired private TradingPairRepository tradingPairRepository;

    @Autowired private ConsumerFactory<String, OrderCommand> consumerFactory;

    @Autowired
    private ConcurrentKafkaListenerContainerFactory<String, OrderCommand>
            orderCommandKafkaListenerContainerFactory;

    @Autowired private KafkaListenerEndpointRegistry listenerEndpointRegistry;

    @DynamicPropertySource
    static void configureKafkaProperties(DynamicPropertyRegistry registry) {
        synchronized (SnapshotRecoveryIT.class) {
            if (kafkaContainer == null || !kafkaContainer.isRunning()) {
                kafkaContainer = new KafkaContainer(KAFKA_IMAGE);
                kafkaContainer.start();
                createTopics(kafkaContainer.getBootstrapServers());
            }
        }
        registry.add("spring.kafka.bootstrap-servers", kafkaContainer::getBootstrapServers);
        registry.add("trading.snapshot.interval-commands", () -> "3");
        registry.add("trading.snapshot.directory", () -> snapshotTempDir.toString());
        registry.add("trading.kafka.consumer.concurrency", () -> "1");
        registry.add("trading.outbox.enabled", () -> "false");
    }

    private static void createTopics(String bootstrapServers) {
        try (AdminClient admin =
                AdminClient.create(
                        Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers))) {
            admin.createTopics(
                            List.of(
                                    new NewTopic(KafkaTopicConstants.ORDER_COMMANDS, 1, (short) 1),
                                    new NewTopic(KafkaTopicConstants.ORDER_EVENTS, 1, (short) 1),
                                    new NewTopic(KafkaTopicConstants.TRADES, 1, (short) 1)))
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

    private static PlaceOrderCommand placeBuy(UUID orderId, String price, Instant timestamp) {
        return new PlaceOrderCommand(
                UUID.randomUUID(),
                timestamp,
                "trace-" + orderId,
                orderId,
                UUID.randomUUID(),
                "client-" + orderId,
                SYMBOL,
                OrderSide.BUY,
                OrderType.LIMIT,
                new BigDecimal(price),
                new BigDecimal("1.0"),
                TimeInForce.GTC,
                null);
    }

    @Test
    @DisplayName(
            "Testcontainers Kafka end-to-end: empty startup readiness, periodic snapshot, restart seek+replay, and strict blocking on error")
    void endToEndSnapshotKafkaReplayAndStrictBlocking() throws Exception {
        // 1. Empty topic startup should automatically transition engine to ACTIVE
        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(
                        () -> {
                            assertThat(consumer.getState()).isEqualTo(EngineLifecycleState.ACTIVE);
                            assertThat(readinessIndicator.isReady()).isTrue();
                            assertThat(readinessIndicator.health().getStatus())
                                    .isEqualTo(Status.UP);
                        });

        // 2. Send 3 commands (interval=3) to trigger automatic periodic snapshot
        Instant baseTime = Instant.parse("2026-01-01T00:00:00Z");
        for (int i = 0; i < 3; i++) {
            kafkaTemplate
                    .send(
                            KafkaTopicConstants.ORDER_COMMANDS,
                            SYMBOL.value(),
                            placeBuy(
                                    UUID.randomUUID(),
                                    String.valueOf(50000 + i),
                                    baseTime.plusSeconds(i)))
                    .get(10, TimeUnit.SECONDS);
        }

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(
                        () -> {
                            Optional<MatchingEngineSnapshot> snapshotOpt =
                                    snapshotService.loadSnapshot(SYMBOL);
                            assertThat(snapshotOpt).isPresent();
                            assertThat(snapshotOpt.get().lastKafkaOffset()).isEqualTo(2L);
                            assertThat(snapshotOpt.get().orderSequence()).isEqualTo(3L);
                            assertThat(snapshotOpt.get().bids()).hasSize(3);
                        });

        // 3. Stop primary listener, send 2 post-snapshot orders while offline, then boot a fresh
        //    recovered OrderCommandConsumer sharing the same snapshot directory & Kafka cluster.
        for (MessageListenerContainer container :
                listenerEndpointRegistry.getListenerContainers()) {
            container.stop();
        }

        UUID replayOrder1 = UUID.randomUUID();
        UUID replayOrder2 = UUID.randomUUID();
        kafkaTemplate
                .send(
                        KafkaTopicConstants.ORDER_COMMANDS,
                        SYMBOL.value(),
                        placeBuy(replayOrder1, "50010", baseTime.plusSeconds(10)))
                .get(10, TimeUnit.SECONDS);
        kafkaTemplate
                .send(
                        KafkaTopicConstants.ORDER_COMMANDS,
                        SYMBOL.value(),
                        placeBuy(replayOrder2, "50011", baseTime.plusSeconds(11)))
                .get(10, TimeUnit.SECONDS);

        // Drain existing ORDER_EVENTS before starting recovered consumer so we can assert zero
        // duplicate events are emitted during replay.
        try (KafkaConsumer<String, String> eventConsumer =
                createStringConsumer("it-events-verifier")) {
            eventConsumer.subscribe(Collections.singletonList(KafkaTopicConstants.ORDER_EVENTS));
            assertThat(drainRecords(eventConsumer)).isNotNegative();

            EngineReadinessIndicator recoveredReadiness = new EngineReadinessIndicator();
            OrderCommandConsumer recoveredConsumer =
                    new OrderCommandConsumer(
                            snapshotService,
                            recoveredReadiness,
                            kafkaTemplate,
                            tradingPairRepository,
                            consumerFactory,
                            new TradingMetrics(Optional.empty()),
                            100L,
                            Duration.ofSeconds(5),
                            10_000);

            ConcurrentMessageListenerContainer<String, OrderCommand> recoveredContainer =
                    orderCommandKafkaListenerContainerFactory.createContainer(
                            KafkaTopicConstants.ORDER_COMMANDS);
            recoveredContainer
                    .getContainerProperties()
                    .setGroupId("matching-engine-recovered-" + UUID.randomUUID());
            recoveredContainer
                    .getContainerProperties()
                    .setMessageListener(new SeekAwareListenerAdapter(recoveredConsumer));
            recoveredContainer.setBeanName("recovered-test-listener");
            recoveredContainer.start();

            try {
                await().atMost(Duration.ofSeconds(15))
                        .untilAsserted(
                                () -> {
                                    assertThat(recoveredConsumer.getState())
                                            .isEqualTo(EngineLifecycleState.ACTIVE);
                                    assertThat(recoveredReadiness.isReady()).isTrue();
                                    MatchingEngine restoredEngine =
                                            recoveredConsumer.getOrCreateEngine(SYMBOL);
                                    // 3 from snapshot + 2 replayed = 5 total (NOT 7!)
                                    assertThat(restoredEngine.getOrderSequence()).isEqualTo(5L);
                                    assertThat(recoveredConsumer.getProcessedCommands())
                                            .isEqualTo(2L);
                                });

                // Replayed orders must NOT emit duplicate OrderAcceptedEvents
                List<ConsumerRecord<String, String>> eventsDuringReplay =
                        pollForRecords(eventConsumer, Duration.ofSeconds(2));
                assertThat(eventsDuringReplay).isEmpty();

                // Sending a live order AFTER recovery MUST emit OrderAcceptedEvent
                UUID liveOrderId = UUID.randomUUID();
                kafkaTemplate
                        .send(
                                KafkaTopicConstants.ORDER_COMMANDS,
                                SYMBOL.value(),
                                placeBuy(liveOrderId, "50012", baseTime.plusSeconds(12)))
                        .get(10, TimeUnit.SECONDS);

                List<ConsumerRecord<String, String>> liveEvents = new ArrayList<>();
                await().atMost(Duration.ofSeconds(10))
                        .untilAsserted(
                                () -> {
                                    liveEvents.addAll(
                                            pollForRecords(eventConsumer, Duration.ofMillis(500)));
                                    assertThat(liveEvents)
                                            .anyMatch(
                                                    r ->
                                                            r.value()
                                                                    .contains(
                                                                            liveOrderId
                                                                                    .toString()));
                                });

                // 4. Send malformed JSON followed by a valid order and verify strict blocking
                //    (never skips — preserves ordering)
                long sequenceBeforeCorrupt =
                        recoveredConsumer.getOrCreateEngine(SYMBOL).getOrderSequence();
                UUID blockedOrderId = UUID.randomUUID();
                try (KafkaProducer<String, byte[]> rawProducer =
                        new KafkaProducer<>(
                                Map.of(
                                        ProducerConfig.BOOTSTRAP_SERVERS_CONFIG,
                                        kafkaContainer.getBootstrapServers(),
                                        ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG,
                                        StringSerializer.class,
                                        ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG,
                                        ByteArraySerializer.class))) {
                    rawProducer
                            .send(
                                    new ProducerRecord<>(
                                            KafkaTopicConstants.ORDER_COMMANDS,
                                            SYMBOL.value(),
                                            "{corrupted-json".getBytes(StandardCharsets.UTF_8)))
                            .get(10, TimeUnit.SECONDS);
                    kafkaTemplate
                            .send(
                                    KafkaTopicConstants.ORDER_COMMANDS,
                                    SYMBOL.value(),
                                    placeBuy(blockedOrderId, "50013", baseTime.plusSeconds(13)))
                            .get(10, TimeUnit.SECONDS);

                    List<ConsumerRecord<String, String>> eventsAfterCorrupt =
                            pollForRecords(eventConsumer, Duration.ofSeconds(2));
                    assertThat(eventsAfterCorrupt)
                            .noneMatch(r -> r.value().contains(blockedOrderId.toString()));
                    assertThat(recoveredConsumer.getOrCreateEngine(SYMBOL).getOrderSequence())
                            .isEqualTo(sequenceBeforeCorrupt);
                }
            } finally {
                recoveredContainer.stop();
            }
        }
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

    private static int drainRecords(KafkaConsumer<String, String> consumer) {
        int drained = 0;
        ConsumerRecords<String, String> polled;
        do {
            polled = consumer.poll(Duration.ofMillis(300));
            drained += polled.count();
        } while (!polled.isEmpty());
        return drained;
    }

    private static List<ConsumerRecord<String, String>> pollForRecords(
            KafkaConsumer<String, String> consumer, Duration duration) {
        List<ConsumerRecord<String, String>> collected = new ArrayList<>();
        ConsumerRecords<String, String> polled = consumer.poll(duration);
        polled.forEach(collected::add);
        return collected;
    }

    private static final class SeekAwareListenerAdapter
            implements AcknowledgingConsumerAwareMessageListener<String, OrderCommand>,
                    ConsumerSeekAware {

        private final OrderCommandConsumer delegate;

        private SeekAwareListenerAdapter(OrderCommandConsumer delegate) {
            this.delegate = delegate;
        }

        @Override
        public void onMessage(
                ConsumerRecord<String, OrderCommand> data,
                Acknowledgment acknowledgment,
                Consumer<?, ?> consumer) {
            delegate.onMessage(data, acknowledgment, consumer);
        }

        @Override
        public void onPartitionsAssigned(
                Map<TopicPartition, Long> assignments, ConsumerSeekCallback callback) {
            delegate.onPartitionsAssigned(assignments, callback);
        }
    }
}
