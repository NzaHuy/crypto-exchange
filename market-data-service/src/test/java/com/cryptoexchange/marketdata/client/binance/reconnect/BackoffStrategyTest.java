package com.cryptoexchange.marketdata.client.binance.reconnect;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class BackoffStrategyTest {

    @Test
    void shouldComputeExponentialBackoffWithoutJitter() {
        // Use a jitter function that returns the bound itself (maximum value)
        BackoffStrategy strategy =
                new BackoffStrategy(
                        Duration.ofSeconds(1),
                        2.0,
                        Duration.ofSeconds(30),
                        Duration.ofSeconds(60),
                        bound -> bound);

        // Attempt 0: 1000ms * 2^0 = 1000ms
        assertThat(strategy.computeNextBackoff()).isEqualTo(Duration.ofMillis(1000));
        assertThat(strategy.getAttemptCount()).isEqualTo(1);

        // Attempt 1: 1000ms * 2^1 = 2000ms
        assertThat(strategy.computeNextBackoff()).isEqualTo(Duration.ofMillis(2000));
        assertThat(strategy.getAttemptCount()).isEqualTo(2);

        // Attempt 2: 1000ms * 2^2 = 4000ms
        assertThat(strategy.computeNextBackoff()).isEqualTo(Duration.ofMillis(4000));

        // Attempt 3: 1000ms * 2^3 = 8000ms
        assertThat(strategy.computeNextBackoff()).isEqualTo(Duration.ofMillis(8000));

        // Attempt 4: 1000ms * 2^4 = 16000ms
        assertThat(strategy.computeNextBackoff()).isEqualTo(Duration.ofMillis(16000));

        // Attempt 5: 1000ms * 2^5 = 32000ms -> capped at max 30000ms
        assertThat(strategy.computeNextBackoff()).isEqualTo(Duration.ofMillis(30000));

        // Attempt 6: Still capped at max 30000ms
        assertThat(strategy.computeNextBackoff()).isEqualTo(Duration.ofMillis(30000));
    }

    @Test
    void shouldProduceValuesWithinJitterRange() {
        BackoffStrategy strategy =
                new BackoffStrategy(
                        Duration.ofSeconds(1),
                        2.0,
                        Duration.ofSeconds(30),
                        Duration.ofSeconds(60),
                        bound -> (long) (bound * 0.5)); // 50% jitter

        Duration backoff = strategy.computeNextBackoff();
        assertThat(backoff).isEqualTo(Duration.ofMillis(500));
    }

    @Test
    void shouldResetImmediately() {
        BackoffStrategy strategy =
                new BackoffStrategy(
                        Duration.ofSeconds(1),
                        2.0,
                        Duration.ofSeconds(30),
                        Duration.ofSeconds(60),
                        bound -> bound);

        strategy.computeNextBackoff();
        strategy.computeNextBackoff();
        assertThat(strategy.getAttemptCount()).isEqualTo(2);

        strategy.reset();
        assertThat(strategy.getAttemptCount()).isEqualTo(0);
    }
}
