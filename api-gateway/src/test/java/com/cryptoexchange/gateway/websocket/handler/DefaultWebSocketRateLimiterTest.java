package com.cryptoexchange.gateway.websocket.handler;

import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.gateway.websocket.config.GatewayWebSocketProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DefaultWebSocketRateLimiterTest {

    private DefaultWebSocketRateLimiter rateLimiter;

    @BeforeEach
    void setUp() {
        GatewayWebSocketProperties properties = new GatewayWebSocketProperties(50, 512, 5);
        rateLimiter = new DefaultWebSocketRateLimiter(properties);
    }

    @Test
    @DisplayName("Should allow up to 5 requests within sliding window and reject 6th")
    void shouldAllowUpToLimitAndRejectSubsequent() {
        String sessionId = "session-test";
        for (int i = 0; i < 5; i++) {
            assertThat(rateLimiter.tryAcquire(sessionId)).isTrue();
        }
        assertThat(rateLimiter.tryAcquire(sessionId)).isFalse();
    }

    @Test
    @DisplayName("Should release session and reset state")
    void shouldReleaseSession() {
        String sessionId = "session-release";
        for (int i = 0; i < 5; i++) {
            assertThat(rateLimiter.tryAcquire(sessionId)).isTrue();
        }
        assertThat(rateLimiter.tryAcquire(sessionId)).isFalse();

        rateLimiter.releaseSession(sessionId);
        assertThat(rateLimiter.tryAcquire(sessionId)).isTrue();
    }

    @Test
    @DisplayName("Should isolate rate limits between different sessions")
    void shouldIsolateRateLimitsBetweenSessions() {
        String sessionA = "session-a";
        String sessionB = "session-b";

        for (int i = 0; i < 5; i++) {
            assertThat(rateLimiter.tryAcquire(sessionA)).isTrue();
        }
        assertThat(rateLimiter.tryAcquire(sessionA)).isFalse();

        // Session B should still have full quota
        assertThat(rateLimiter.tryAcquire(sessionB)).isTrue();
    }

    @Test
    @DisplayName("Should return false for null sessionId")
    void shouldReturnFalseForNullSessionId() {
        assertThat(rateLimiter.tryAcquire(null)).isFalse();
    }
}
