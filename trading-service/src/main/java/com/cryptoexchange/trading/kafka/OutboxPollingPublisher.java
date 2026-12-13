package com.cryptoexchange.trading.kafka;

import com.cryptoexchange.trading.config.OutboxProperties;
import com.cryptoexchange.trading.domain.OutboxEvent;
import com.cryptoexchange.trading.repository.OutboxEventRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import org.apache.kafka.common.errors.CorruptRecordException;
import org.apache.kafka.common.errors.InvalidTopicException;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.SerializationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Scheduled polling publisher that relays PENDING transactional outbox events to Kafka using {@code
 * FOR UPDATE SKIP LOCKED} row locking, sequential fail-fast batch delivery, poison-pill isolation,
 * and poller-level exponential backoff.
 */
@Component
public class OutboxPollingPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPollingPublisher.class);

    private static final String METRIC_PUBLISHED = "trading.outbox.published";
    private static final String METRIC_RETRY = "trading.outbox.retry";
    private static final String METRIC_FAILED = "trading.outbox.failed";
    private static final String METRIC_LATENCY = "trading.outbox.publish.latency";
    private static final String TAG_TOPIC = "topic";
    private static final String TAG_EVENT_TYPE = "event_type";
    private static final String TAG_REASON = "reason";
    private static final String REASON_NON_RETRYABLE = "non_retryable";
    private static final String REASON_MAX_RETRIES = "max_retries_exceeded";

    private final OutboxEventRepository outboxEventRepository;
    private final OutboxKafkaSender outboxKafkaSender;
    private final TransactionTemplate transactionTemplate;
    private final OutboxProperties properties;
    private final MeterRegistry meterRegistry;
    private final Clock clock;

    private int consecutiveFailures;
    private Instant nextAllowedPollAt;

    public OutboxPollingPublisher(
            OutboxEventRepository outboxEventRepository,
            OutboxKafkaSender outboxKafkaSender,
            TransactionTemplate transactionTemplate,
            OutboxProperties properties,
            Optional<MeterRegistry> meterRegistry,
            Optional<Clock> clock) {
        this.outboxEventRepository = outboxEventRepository;
        this.outboxKafkaSender = outboxKafkaSender;
        this.transactionTemplate = transactionTemplate;
        this.properties = properties;
        this.meterRegistry = meterRegistry.orElse(null);
        this.clock = clock.orElse(Clock.systemUTC());
    }

    /**
     * Polls pending outbox events and publishes them to Kafka, draining consecutive full batches up
     * to {@link OutboxProperties#maxBatchesPerTick()}.
     */
    @Scheduled(fixedDelayString = "${trading.outbox.poll-interval-ms:100}")
    public void pollAndPublish() {
        if (!properties.enabled()) {
            return;
        }
        Instant now = clock.instant();
        if (nextAllowedPollAt != null && now.isBefore(nextAllowedPollAt)) {
            return;
        }

        for (int batch = 0; batch < properties.maxBatchesPerTick(); batch++) {
            BatchOutcome outcome = publishBatch();
            if (outcome.hadTransientFailure()) {
                scheduleBackoff();
                return;
            }
            resetBackoff();
            if (outcome.fetchedCount() < properties.batchSize()) {
                return;
            }
        }
    }

    private BatchOutcome publishBatch() {
        BatchOutcome outcome =
                transactionTemplate.execute(
                        status -> {
                            List<OutboxEvent> pending =
                                    outboxEventRepository.findPendingForUpdateSkipLocked(
                                            properties.batchSize());
                            if (pending.isEmpty()) {
                                return new BatchOutcome(0, false);
                            }
                            for (OutboxEvent event : pending) {
                                DeliveryOutcome delivery = deliverEvent(event);
                                if (delivery == DeliveryOutcome.TRANSIENT_FAILURE) {
                                    return new BatchOutcome(pending.size(), true);
                                }
                            }
                            return new BatchOutcome(pending.size(), false);
                        });
        return outcome != null ? outcome : new BatchOutcome(0, false);
    }

    private DeliveryOutcome deliverEvent(OutboxEvent event) {
        try {
            outboxKafkaSender.send(event, properties.sendTimeout());
            Instant publishedAt = clock.instant();
            event.markPublished(publishedAt);
            outboxEventRepository.save(event);
            recordPublished(event, publishedAt);
            return DeliveryOutcome.PUBLISHED;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            handleTransientFailure(event, ex);
            return DeliveryOutcome.TRANSIENT_FAILURE;
        } catch (Exception ex) {
            Throwable cause = unwrapCause(ex);
            if (isNonRetryable(cause)) {
                event.markFailed();
                outboxEventRepository.save(event);
                log.error(
                        "RECONCILIATION_REQUIRED: Non-retryable outbox publish failure"
                                + " [outboxEventId={}, aggregateId={}, topic={}, eventType={}]",
                        event.getId(),
                        event.getAggregateId(),
                        event.getTopic(),
                        event.getEventType(),
                        cause);
                recordFailed(event, REASON_NON_RETRYABLE);
                return DeliveryOutcome.POISON_PILL;
            }
            handleTransientFailure(event, cause);
            return DeliveryOutcome.TRANSIENT_FAILURE;
        }
    }

    private void handleTransientFailure(OutboxEvent event, Throwable cause) {
        int attempts = event.incrementRetryCount();
        if (attempts >= properties.maxRetries()) {
            event.markFailed();
            log.error(
                    "RECONCILIATION_REQUIRED: Outbox event exhausted max retries ({})"
                            + " [outboxEventId={}, aggregateId={}, topic={}, eventType={}]",
                    properties.maxRetries(),
                    event.getId(),
                    event.getAggregateId(),
                    event.getTopic(),
                    event.getEventType(),
                    cause);
            recordFailed(event, REASON_MAX_RETRIES);
        } else {
            log.warn(
                    "Transient outbox publish failure (attempt {}/{})"
                            + " [outboxEventId={}, aggregateId={}, topic={}, eventType={}]: {}",
                    attempts,
                    properties.maxRetries(),
                    event.getId(),
                    event.getAggregateId(),
                    event.getTopic(),
                    event.getEventType(),
                    cause.getMessage());
            recordRetry(event);
        }
        outboxEventRepository.save(event);
    }

    private void scheduleBackoff() {
        consecutiveFailures++;
        long shift = Math.min(consecutiveFailures - 1, 20);
        long multiplier = 1L << shift;
        long initialMs = properties.initialBackoff().toMillis();
        long maxMs = properties.maxBackoff().toMillis();
        long delayMs;
        if (initialMs > 0 && multiplier > maxMs / initialMs) {
            delayMs = maxMs;
        } else {
            delayMs = Math.min(initialMs * multiplier, maxMs);
        }
        nextAllowedPollAt = clock.instant().plusMillis(delayMs);
    }

    private void resetBackoff() {
        consecutiveFailures = 0;
        nextAllowedPollAt = null;
    }

    private static Throwable unwrapCause(Exception ex) {
        if (ex instanceof ExecutionException && ex.getCause() != null) {
            return ex.getCause();
        }
        return ex;
    }

    private static boolean isNonRetryable(Throwable cause) {
        Throwable current = cause;
        while (current != null) {
            if (current instanceof RecordTooLargeException
                    || current instanceof SerializationException
                    || current instanceof InvalidTopicException
                    || current instanceof CorruptRecordException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private void recordPublished(OutboxEvent event, Instant publishedAt) {
        if (meterRegistry == null) {
            return;
        }
        meterRegistry
                .counter(
                        METRIC_PUBLISHED,
                        TAG_TOPIC,
                        event.getTopic(),
                        TAG_EVENT_TYPE,
                        event.getEventType())
                .increment();
        Duration latency = Duration.between(event.getCreatedAt(), publishedAt);
        if (latency.isNegative()) {
            latency = Duration.ZERO;
        }
        meterRegistry
                .timer(
                        METRIC_LATENCY,
                        TAG_TOPIC,
                        event.getTopic(),
                        TAG_EVENT_TYPE,
                        event.getEventType())
                .record(latency);
    }

    private void recordRetry(OutboxEvent event) {
        if (meterRegistry == null) {
            return;
        }
        meterRegistry
                .counter(
                        METRIC_RETRY,
                        TAG_TOPIC,
                        event.getTopic(),
                        TAG_EVENT_TYPE,
                        event.getEventType())
                .increment();
    }

    private void recordFailed(OutboxEvent event, String reason) {
        if (meterRegistry == null) {
            return;
        }
        meterRegistry
                .counter(
                        METRIC_FAILED,
                        TAG_TOPIC,
                        event.getTopic(),
                        TAG_EVENT_TYPE,
                        event.getEventType(),
                        TAG_REASON,
                        reason)
                .increment();
    }

    private record BatchOutcome(int fetchedCount, boolean hadTransientFailure) {}

    private enum DeliveryOutcome {
        PUBLISHED,
        POISON_PILL,
        TRANSIENT_FAILURE
    }
}
