package com.cryptoexchange.trading.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.cryptoexchange.trading.engine.EngineLifecycleState;
import java.time.Duration;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.listener.MessageListenerContainer;

/**
 * Shared readiness helpers for Kafka-backed integration tests in {@code trading-service}.
 *
 * <p>Waiting solely for {@link EngineLifecycleState#ACTIVE} is racy when Kafka assigns partitions
 * one thread at a time: a command sent before all child containers finish assignment can be
 * replayed silently during {@code RECOVERY}, suppressing its outbound domain events.
 */
public final class KafkaListenerTestSupport {

    private static final String MATCHING_ENGINE_GROUP = "matching-engine";
    private static final String DB_SYNC_GROUP = "trading-db-sync";
    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);

    private KafkaListenerTestSupport() {}

    public static ConcurrentMessageListenerContainer<?, ?> awaitMatchingEngineReady(
            KafkaListenerEndpointRegistry registry,
            OrderCommandConsumer consumer,
            int partitionCount) {
        ConcurrentMessageListenerContainer<?, ?> container =
                findConcurrentContainer(registry, MATCHING_ENGINE_GROUP);
        assertThat(container.getConcurrency()).isEqualTo(partitionCount);

        await().atMost(DEFAULT_TIMEOUT)
                .untilAsserted(
                        () -> {
                            assertThat(container.getContainers())
                                    .hasSize(partitionCount)
                                    .allSatisfy(
                                            child -> {
                                                assertThat(child.getAssignedPartitions())
                                                        .hasSize(1);
                                                assertThat(hasCompletedInitialFetch(child))
                                                        .isTrue();
                                            });
                            assertThat(consumer.getState()).isEqualTo(EngineLifecycleState.ACTIVE);
                        });
        return container;
    }

    public static void awaitDbSyncReady(
            KafkaListenerEndpointRegistry registry, int expectedTopics, int partitionCount) {
        ConcurrentMessageListenerContainer<?, ?> container =
                findConcurrentContainer(registry, DB_SYNC_GROUP);
        int expectedTotalPartitions = expectedTopics * partitionCount;

        await().atMost(DEFAULT_TIMEOUT)
                .untilAsserted(
                        () -> {
                            int totalAssigned =
                                    container.getContainers().stream()
                                            .mapToInt(
                                                    child ->
                                                            child.getAssignedPartitions() != null
                                                                    ? child.getAssignedPartitions()
                                                                            .size()
                                                                    : 0)
                                            .sum();
                            assertThat(totalAssigned).isEqualTo(expectedTotalPartitions);
                            assertThat(container.getContainers())
                                    .allSatisfy(
                                            child ->
                                                    assertThat(hasCompletedInitialFetch(child))
                                                            .isTrue());
                        });
    }

    public static void awaitConsumerAssignment(
            KafkaConsumer<String, String> consumer, int expectedPartitions) {
        await().atMost(DEFAULT_TIMEOUT)
                .until(
                        () -> {
                            consumer.poll(Duration.ofMillis(100));
                            return consumer.assignment().size() == expectedPartitions;
                        });
    }

    private static ConcurrentMessageListenerContainer<?, ?> findConcurrentContainer(
            KafkaListenerEndpointRegistry registry, String groupId) {
        MessageListenerContainer container =
                registry.getListenerContainers().stream()
                        .filter(listener -> groupId.equals(listener.getGroupId()))
                        .findFirst()
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "Listener container not found for group "
                                                        + groupId));
        assertThat(container).isInstanceOf(ConcurrentMessageListenerContainer.class);
        return (ConcurrentMessageListenerContainer<?, ?>) container;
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
