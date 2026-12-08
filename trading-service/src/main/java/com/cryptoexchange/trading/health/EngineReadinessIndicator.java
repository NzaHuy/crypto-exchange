package com.cryptoexchange.trading.health;

import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;

/**
 * Readiness health indicator reflecting whether the trading service matching engine has completed
 * Kafka replay recovery and is ready to process new traffic.
 */
@Component
public class EngineReadinessIndicator implements HealthIndicator {

    private final AtomicBoolean ready = new AtomicBoolean(false);
    private volatile String statusMessage = "RECOVERY: Engine is recovering state from Kafka";

    public void setReady(boolean isReady, String message) {
        this.ready.set(isReady);
        this.statusMessage = message;
    }

    public boolean isReady() {
        return ready.get();
    }

    public String getStatusMessage() {
        return statusMessage;
    }

    @Override
    public Health health() {
        if (ready.get()) {
            return Health.up().withDetail("engineStatus", statusMessage).build();
        }
        return Health.down().withDetail("engineStatus", statusMessage).build();
    }
}
