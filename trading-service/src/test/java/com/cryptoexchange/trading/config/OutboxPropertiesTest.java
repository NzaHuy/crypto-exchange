package com.cryptoexchange.trading.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OutboxPropertiesTest {

    @Test
    @DisplayName("compact constructor applies safe defaults for null or non-positive values")
    void appliesDefaultsForInvalidInputs() {
        OutboxProperties props =
                new OutboxProperties(
                        false,
                        0L,
                        -1,
                        0,
                        -5,
                        Duration.ZERO,
                        Duration.ofSeconds(-1),
                        null,
                        0,
                        -10,
                        0);

        assertThat(props.enabled()).isFalse();
        assertThat(props.pollIntervalMs()).isEqualTo(OutboxProperties.DEFAULT_POLL_INTERVAL_MS);
        assertThat(props.batchSize()).isEqualTo(OutboxProperties.DEFAULT_BATCH_SIZE);
        assertThat(props.maxBatchesPerTick())
                .isEqualTo(OutboxProperties.DEFAULT_MAX_BATCHES_PER_TICK);
        assertThat(props.maxRetries()).isEqualTo(OutboxProperties.DEFAULT_MAX_RETRIES);
        assertThat(props.sendTimeout()).isEqualTo(OutboxProperties.DEFAULT_SEND_TIMEOUT);
        assertThat(props.initialBackoff()).isEqualTo(OutboxProperties.DEFAULT_INITIAL_BACKOFF);
        assertThat(props.maxBackoff()).isEqualTo(OutboxProperties.DEFAULT_MAX_BACKOFF);
        assertThat(props.producerMaxBlockMs())
                .isEqualTo(OutboxProperties.DEFAULT_PRODUCER_MAX_BLOCK_MS);
        assertThat(props.producerRequestTimeoutMs())
                .isEqualTo(OutboxProperties.DEFAULT_PRODUCER_REQUEST_TIMEOUT_MS);
        assertThat(props.producerDeliveryTimeoutMs())
                .isEqualTo(OutboxProperties.DEFAULT_PRODUCER_DELIVERY_TIMEOUT_MS);
    }
}
