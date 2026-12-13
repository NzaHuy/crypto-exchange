package com.cryptoexchange.trading.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuration properties for the transactional outbox polling publisher and its dedicated
 * idempotent Kafka producer.
 */
@ConfigurationProperties(prefix = "trading.outbox")
public record OutboxProperties(
        @DefaultValue("true") boolean enabled,
        long pollIntervalMs,
        int batchSize,
        int maxBatchesPerTick,
        int maxRetries,
        Duration sendTimeout,
        Duration initialBackoff,
        Duration maxBackoff,
        int producerMaxBlockMs,
        int producerRequestTimeoutMs,
        int producerDeliveryTimeoutMs) {

    public static final long DEFAULT_POLL_INTERVAL_MS = 100L;
    public static final int DEFAULT_BATCH_SIZE = 50;
    public static final int DEFAULT_MAX_BATCHES_PER_TICK = 10;
    public static final int DEFAULT_MAX_RETRIES = 10;
    public static final Duration DEFAULT_SEND_TIMEOUT = Duration.ofSeconds(5);
    public static final Duration DEFAULT_INITIAL_BACKOFF = Duration.ofSeconds(1);
    public static final Duration DEFAULT_MAX_BACKOFF = Duration.ofSeconds(10);
    public static final int DEFAULT_PRODUCER_MAX_BLOCK_MS = 3000;
    public static final int DEFAULT_PRODUCER_REQUEST_TIMEOUT_MS = 3000;
    public static final int DEFAULT_PRODUCER_DELIVERY_TIMEOUT_MS = 5000;

    public OutboxProperties {
        pollIntervalMs = pollIntervalMs > 0 ? pollIntervalMs : DEFAULT_POLL_INTERVAL_MS;
        batchSize = batchSize > 0 ? batchSize : DEFAULT_BATCH_SIZE;
        maxBatchesPerTick =
                maxBatchesPerTick > 0 ? maxBatchesPerTick : DEFAULT_MAX_BATCHES_PER_TICK;
        maxRetries = maxRetries > 0 ? maxRetries : DEFAULT_MAX_RETRIES;
        sendTimeout =
                (sendTimeout != null && !sendTimeout.isNegative() && !sendTimeout.isZero())
                        ? sendTimeout
                        : DEFAULT_SEND_TIMEOUT;
        initialBackoff =
                (initialBackoff != null && !initialBackoff.isNegative() && !initialBackoff.isZero())
                        ? initialBackoff
                        : DEFAULT_INITIAL_BACKOFF;
        maxBackoff =
                (maxBackoff != null && !maxBackoff.isNegative() && !maxBackoff.isZero())
                        ? maxBackoff
                        : DEFAULT_MAX_BACKOFF;
        producerMaxBlockMs =
                producerMaxBlockMs > 0 ? producerMaxBlockMs : DEFAULT_PRODUCER_MAX_BLOCK_MS;
        producerRequestTimeoutMs =
                producerRequestTimeoutMs > 0
                        ? producerRequestTimeoutMs
                        : DEFAULT_PRODUCER_REQUEST_TIMEOUT_MS;
        producerDeliveryTimeoutMs =
                producerDeliveryTimeoutMs > 0
                        ? producerDeliveryTimeoutMs
                        : DEFAULT_PRODUCER_DELIVERY_TIMEOUT_MS;
    }

    /** Returns a properties instance populated with production defaults. */
    public static OutboxProperties defaults() {
        return new OutboxProperties(
                true,
                DEFAULT_POLL_INTERVAL_MS,
                DEFAULT_BATCH_SIZE,
                DEFAULT_MAX_BATCHES_PER_TICK,
                DEFAULT_MAX_RETRIES,
                DEFAULT_SEND_TIMEOUT,
                DEFAULT_INITIAL_BACKOFF,
                DEFAULT_MAX_BACKOFF,
                DEFAULT_PRODUCER_MAX_BLOCK_MS,
                DEFAULT_PRODUCER_REQUEST_TIMEOUT_MS,
                DEFAULT_PRODUCER_DELIVERY_TIMEOUT_MS);
    }
}
