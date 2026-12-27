package com.cryptoexchange.wallet.kafka;

import com.cryptoexchange.common.constant.KafkaTopicConstants;
import com.cryptoexchange.common.enums.BalanceUpdateReason;
import com.cryptoexchange.common.event.BalanceUpdatedEvent;
import com.cryptoexchange.wallet.domain.Balance;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.f4b6a3.uuid.UuidCreator;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Publishes authoritative {@link BalanceUpdatedEvent} snapshots to Kafka after the enclosing
 * database transaction commits.
 *
 * <p>Delivery is best-effort real-time notification dispatched onto a bounded single-threaded
 * executor so {@code afterCommit()} never blocks HTTP or settlement threads while preserving
 * publication order. Broker, serialization, or queue-saturation failures are logged and counted
 * without rolling back or failing financial database transactions.
 */
@Component
public class BalanceEventPublisher implements DisposableBean {

    public static final UUID TREASURY_USER_ID = new UUID(0, 0);

    private static final Logger log = LoggerFactory.getLogger(BalanceEventPublisher.class);
    private static final String TRACE_ID_MDC_KEY = "traceId";
    private static final int DEFAULT_QUEUE_CAPACITY = 10_000;

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final Counter publishedCounter;
    private final Counter failedCounter;
    private final boolean enabled;
    private final Executor dispatchExecutor;

    @Autowired
    public BalanceEventPublisher(
            KafkaTemplate<String, String> kafkaTemplate,
            ObjectMapper objectMapper,
            Optional<MeterRegistry> meterRegistry,
            @Value("${wallet.balance-events.enabled:true}") boolean enabled) {
        this(kafkaTemplate, objectMapper, meterRegistry, enabled, createDefaultExecutor());
    }

    BalanceEventPublisher(
            KafkaTemplate<String, String> kafkaTemplate,
            ObjectMapper objectMapper,
            Optional<MeterRegistry> meterRegistry) {
        this(kafkaTemplate, objectMapper, meterRegistry, true, Runnable::run);
    }

    BalanceEventPublisher(
            KafkaTemplate<String, String> kafkaTemplate,
            ObjectMapper objectMapper,
            Optional<MeterRegistry> meterRegistry,
            boolean enabled,
            Executor dispatchExecutor) {
        this.kafkaTemplate =
                Objects.requireNonNull(kafkaTemplate, "kafkaTemplate must not be null");
        this.objectMapper =
                Objects.requireNonNull(objectMapper, "objectMapper must not be null").copy();
        this.publishedCounter =
                meterRegistry
                        .map(
                                registry ->
                                        Counter.builder("wallet.balance-events.published")
                                                .description(
                                                        "Number of balance update events published to Kafka")
                                                .register(registry))
                        .orElse(null);
        this.failedCounter =
                meterRegistry
                        .map(
                                registry ->
                                        Counter.builder("wallet.balance-events.failed")
                                                .description(
                                                        "Number of balance update events that failed to publish")
                                                .register(registry))
                        .orElse(null);
        this.enabled = enabled;
        this.dispatchExecutor =
                Objects.requireNonNull(dispatchExecutor, "dispatchExecutor must not be null");
    }

    @Override
    public void destroy() {
        if (!(dispatchExecutor instanceof ExecutorService executorService)) {
            return;
        }
        executorService.shutdown();
        try {
            if (!executorService.awaitTermination(2, TimeUnit.SECONDS)) {
                executorService.shutdownNow();
            }
        } catch (InterruptedException ex) {
            executorService.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Schedules publication of one batched {@link BalanceUpdatedEvent} per user after the current
     * database transaction commits.
     *
     * <p>Skips treasury accounts, empty lists, and deduplicates multiple updates to the same asset
     * by keeping the final post-mutation balance snapshot.
     *
     * @param userId owner of the mutated balances
     * @param reason business cause of the mutation
     * @param referenceId originating trade, order, or transaction identifier (nullable)
     * @param updatedBalances post-mutation balance rows collected during the transaction
     * @param timestamp event occurrence instant
     */
    public void publishAfterCommit(
            UUID userId,
            BalanceUpdateReason reason,
            String referenceId,
            List<Balance> updatedBalances,
            Instant timestamp) {
        if (!enabled
                || userId == null
                || TREASURY_USER_ID.equals(userId)
                || updatedBalances == null
                || updatedBalances.isEmpty()) {
            return;
        }

        Map<String, Balance> latestByAsset = new LinkedHashMap<>();
        for (Balance balance : updatedBalances) {
            if (balance != null && userId.equals(balance.userId())) {
                latestByAsset.put(balance.asset(), balance);
            }
        }
        if (latestByAsset.isEmpty()) {
            return;
        }

        List<BalanceUpdatedEvent.BalanceSnapshot> snapshots =
                latestByAsset.values().stream()
                        .map(
                                b ->
                                        BalanceUpdatedEvent.BalanceSnapshot.of(
                                                b.asset(), b.available(), b.locked()))
                        .toList();

        BalanceUpdatedEvent event =
                new BalanceUpdatedEvent(
                        UuidCreator.getTimeOrderedEpoch(),
                        timestamp != null ? timestamp : Instant.now(),
                        MDC.get(TRACE_ID_MDC_KEY),
                        userId,
                        reason,
                        referenceId,
                        snapshots);

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            submitAsync(event);
                        }
                    });
        } else {
            submitAsync(event);
        }
    }

    /**
     * Convenience overload for grouping settlement mutations across multiple users in one
     * transaction, excluding treasury accounts and preserving the latest balance per asset.
     *
     * @param reason business cause of the mutation
     * @param referenceId originating trade or order identifier (nullable)
     * @param updatedBalances all balance rows modified during the transaction
     * @param timestamp event occurrence instant
     */
    public void publishGroupedAfterCommit(
            BalanceUpdateReason reason,
            String referenceId,
            List<Balance> updatedBalances,
            Instant timestamp) {
        if (!enabled || updatedBalances == null || updatedBalances.isEmpty()) {
            return;
        }
        Map<UUID, List<Balance>> byUser = new LinkedHashMap<>();
        for (Balance balance : updatedBalances) {
            if (balance == null || TREASURY_USER_ID.equals(balance.userId())) {
                continue;
            }
            byUser.computeIfAbsent(balance.userId(), ignored -> new ArrayList<>()).add(balance);
        }
        for (Map.Entry<UUID, List<Balance>> entry : byUser.entrySet()) {
            publishAfterCommit(entry.getKey(), reason, referenceId, entry.getValue(), timestamp);
        }
    }

    private void submitAsync(BalanceUpdatedEvent event) {
        try {
            dispatchExecutor.execute(() -> sendAsync(event));
        } catch (RejectedExecutionException ex) {
            recordFailure(event, "enqueue", ex);
        }
    }

    private void sendAsync(BalanceUpdatedEvent event) {
        final String payload;
        try {
            payload = objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException ex) {
            recordFailure(event, "serialize", ex);
            return;
        }

        try {
            kafkaTemplate
                    .send(KafkaTopicConstants.BALANCE_EVENTS, event.userId().toString(), payload)
                    .whenComplete(
                            (result, ex) -> {
                                if (ex != null) {
                                    recordFailure(event, "publish", ex);
                                } else {
                                    increment(publishedCounter);
                                }
                            });
        } catch (RuntimeException ex) {
            recordFailure(event, "send", ex);
        }
    }

    private void recordFailure(BalanceUpdatedEvent event, String action, Throwable ex) {
        increment(failedCounter);
        log.warn(
                "Failed to {} BalanceUpdatedEvent eventId={} userId={} reason={}: {}",
                action,
                event.eventId(),
                event.userId(),
                event.reason(),
                ex.getMessage());
    }

    private static ExecutorService createDefaultExecutor() {
        return new ThreadPoolExecutor(
                1,
                1,
                0L,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(DEFAULT_QUEUE_CAPACITY),
                runnable -> {
                    Thread thread = new Thread(runnable, "balance-event-publisher");
                    thread.setDaemon(true);
                    return thread;
                });
    }

    private static void increment(Counter counter) {
        if (counter != null) {
            counter.increment();
        }
    }
}
