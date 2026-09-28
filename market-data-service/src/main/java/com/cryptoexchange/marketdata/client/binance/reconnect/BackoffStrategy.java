package com.cryptoexchange.marketdata.client.binance.reconnect;

import com.cryptoexchange.marketdata.client.binance.config.BinanceProperties.ReconnectProperties;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.LongFunction;

/**
 * State machine managing exponential backoff reconnection with full jitter.
 *
 * <p>Formula: {@code sleep = random(0, min(maxBackoff, initial * multiplier^attempt))}
 */
public class BackoffStrategy {

    private final Duration initialBackoff;
    private final double multiplier;
    private final Duration maxBackoff;
    private final Duration healthyThreshold;
    private final LongFunction<Long> jitterFunction;

    private int attemptCount = 0;
    private Instant connectedAt = null;

    public BackoffStrategy(ReconnectProperties properties) {
        this(
                properties,
                bound -> bound <= 0 ? 0L : ThreadLocalRandom.current().nextLong(bound + 1));
    }

    public BackoffStrategy(ReconnectProperties properties, LongFunction<Long> jitterFunction) {
        Objects.requireNonNull(properties, "properties cannot be null");
        this.initialBackoff =
                Objects.requireNonNull(
                        properties.getInitialBackoff(), "initialBackoff cannot be null");
        this.multiplier = properties.getMultiplier();
        this.maxBackoff =
                Objects.requireNonNull(properties.getMaxBackoff(), "maxBackoff cannot be null");
        this.healthyThreshold =
                Objects.requireNonNull(
                        properties.getHealthyThreshold(), "healthyThreshold cannot be null");
        this.jitterFunction =
                Objects.requireNonNull(jitterFunction, "jitterFunction cannot be null");
    }

    /**
     * @deprecated Use {@link #BackoffStrategy(ReconnectProperties, LongFunction)} instead to bundle
     *     timing parameters.
     */
    @Deprecated(since = "0.1", forRemoval = true)
    public BackoffStrategy(
            Duration initialBackoff,
            double multiplier,
            Duration maxBackoff,
            Duration healthyThreshold,
            LongFunction<Long> jitterFunction) {
        this(
                createProperties(initialBackoff, multiplier, maxBackoff, healthyThreshold),
                jitterFunction);
    }

    private static ReconnectProperties createProperties(
            Duration initialBackoff,
            double multiplier,
            Duration maxBackoff,
            Duration healthyThreshold) {
        ReconnectProperties p = new ReconnectProperties();
        p.setInitialBackoff(initialBackoff);
        p.setMultiplier(multiplier);
        p.setMaxBackoff(maxBackoff);
        p.setHealthyThreshold(healthyThreshold);
        return p;
    }

    /** Marks the moment a connection was successfully established. */
    public synchronized void recordConnected() {
        this.connectedAt = Instant.now();
    }

    /**
     * Resets attempt count if the connection has been healthy for longer than {@code
     * healthyThreshold}.
     */
    public synchronized void checkHealthyAndReset() {
        if (connectedAt != null) {
            Duration uptime = Duration.between(connectedAt, Instant.now());
            if (uptime.compareTo(healthyThreshold) >= 0) {
                this.attemptCount = 0;
            }
        }
    }

    /** Resets attempt count immediately (e.g. on clean manual reconnect). */
    public synchronized void reset() {
        this.attemptCount = 0;
        this.connectedAt = null;
    }

    /** Computes the next backoff duration with full jitter and increments attempt count. */
    public synchronized Duration computeNextBackoff() {
        checkHealthyAndReset();

        long initialMs = initialBackoff.toMillis();
        long maxMs = maxBackoff.toMillis();

        double calculated = initialMs * Math.pow(multiplier, attemptCount);
        long cappedMs = Math.min(maxMs, Math.round(calculated));
        long jitteredMs = jitterFunction.apply(cappedMs);

        attemptCount++;
        connectedAt = null;

        return Duration.ofMillis(jitteredMs);
    }

    public synchronized int getAttemptCount() {
        return attemptCount;
    }
}
