package com.cryptoexchange.trading.health;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.Status;

class EngineReadinessIndicatorTest {

    @Test
    @DisplayName("indicator defaults to DOWN in RECOVERY state")
    void defaultStateIsDown() {
        EngineReadinessIndicator indicator = new EngineReadinessIndicator();
        assertThat(indicator.isReady()).isFalse();
        Health health = indicator.health();
        assertThat(health.getStatus()).isEqualTo(Status.DOWN);
        assertThat(health.getDetails()).containsKey("engineStatus");
    }

    @Test
    @DisplayName("setReady updates state and returns UP health")
    void setReadyUpdatesHealth() {
        EngineReadinessIndicator indicator = new EngineReadinessIndicator();
        indicator.setReady(true, "ACTIVE: Ready for orders");
        assertThat(indicator.isReady()).isTrue();
        assertThat(indicator.getStatusMessage()).isEqualTo("ACTIVE: Ready for orders");
        Health health = indicator.health();
        assertThat(health.getStatus()).isEqualTo(Status.UP);
        assertThat(health.getDetails().get("engineStatus")).isEqualTo("ACTIVE: Ready for orders");
    }
}
