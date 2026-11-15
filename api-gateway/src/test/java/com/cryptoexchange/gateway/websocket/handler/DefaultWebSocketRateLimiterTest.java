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
        rateLimiter = new DefaultWebSocketRateLimiter(GatewayWebSocketProperties.DEFAULT);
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

    @Test
    @DisplayName("Should replenish quota once sliding window duration elapses")
    void slidingWindowState_shouldReplenishQuotaAfterWindowExpires() {
        long windowSizeNs = DefaultWebSocketRateLimiter.WINDOW_SIZE_NS;
        DefaultWebSocketRateLimiter.SlidingWindowState state =
                new DefaultWebSocketRateLimiter.SlidingWindowState(1_000L);

        long t0 = 10_000_000_000L;
        for (int i = 0; i < 5; i++) {
            assertThat(state.tryAcquire(t0 + i * 100_000L, 5, windowSizeNs)).isTrue();
        }
        // 6th within the same 1-second window must be rejected
        assertThat(state.tryAcquire(t0 + 500_000_000L, 5, windowSizeNs)).isFalse();

        // After window duration passes, earlier timestamps slide out
        long t1 = t0 + windowSizeNs + 1L;
        assertThat(state.tryAcquire(t1, 5, windowSizeNs)).isTrue();
    }

    @Test
    @DisplayName("Should evict idle sessions during passive sweep")
    void shouldEvictIdleSessions() {
        rateLimiter.tryAcquire("session-idle");
        assertThat(rateLimiter.getTrackedSessionCount()).isEqualTo(1);

        long now = System.nanoTime();
        // Sweep with current time -> not evicted
        rateLimiter.evictStaleSessions(now);
        assertThat(rateLimiter.getTrackedSessionCount()).isEqualTo(1);

        // Sweep with time beyond 10-minute idle threshold -> evicted
        long tStale =
                now + DefaultWebSocketRateLimiter.IDLE_EVICTION_THRESHOLD_NS + 10_000_000_000L;
        rateLimiter.evictStaleSessions(tStale);
        assertThat(rateLimiter.getTrackedSessionCount()).isZero();
    }

    @Test
    @DisplayName("Should fall back to default properties when properties argument is null")
    void shouldFallbackWhenPropertiesNull() {
        DefaultWebSocketRateLimiter limiter = new DefaultWebSocketRateLimiter(null);
        for (int i = 0; i < 5; i++) {
            assertThat(limiter.tryAcquire("test-null-prop")).isTrue();
        }
        assertThat(limiter.tryAcquire("test-null-prop")).isFalse();
    }
}
