package com.cryptoexchange.gateway.websocket.handler;

import com.cryptoexchange.gateway.websocket.config.GatewayWebSocketProperties;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Default in-memory implementation of WebSocketRateLimiter using a sliding window algorithm over a
 * rolling 1-second (1,000,000,000 nanoseconds) duration backed by monotonic time to prevent
 * boundary burst loopholes and eliminate NTP clock skew vulnerabilities.
 */
@Component
public class DefaultWebSocketRateLimiter implements WebSocketRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(DefaultWebSocketRateLimiter.class);

    static final long WINDOW_SIZE_NS = 1_000_000_000L;
    static final int MAX_SESSIONS_THRESHOLD = 10_000;
    static final long IDLE_EVICTION_THRESHOLD_NS = 600_000_000_000L; // 10 minutes
    static final long MIN_EVICTION_INTERVAL_NS = 60_000_000_000L; // At most once every 60 seconds

    private final int maxMessagesPerSecond;
    private final ConcurrentMap<String, SlidingWindowState> sessionLimits =
            new ConcurrentHashMap<>();
    private final java.util.concurrent.atomic.AtomicLong lastEvictionNano =
            new java.util.concurrent.atomic.AtomicLong(0);

    public DefaultWebSocketRateLimiter(GatewayWebSocketProperties properties) {
        this.maxMessagesPerSecond =
                (properties != null ? properties : GatewayWebSocketProperties.DEFAULT)
                        .maxControlMessagesPerSecond();
    }

    @Override
    public boolean tryAcquire(String sessionId) {
        if (sessionId == null) {
            return false;
        }
        long now = System.nanoTime();
        if (sessionLimits.size() > MAX_SESSIONS_THRESHOLD) {
            long last = lastEvictionNano.get();
            if (now - last > MIN_EVICTION_INTERVAL_NS
                    && lastEvictionNano.compareAndSet(last, now)) {
                evictStaleSessions(now);
            }
        }
        SlidingWindowState state =
                sessionLimits.computeIfAbsent(sessionId, id -> new SlidingWindowState(now));
        return state.tryAcquire(now, maxMessagesPerSecond, WINDOW_SIZE_NS);
    }

    @Override
    public void releaseSession(String sessionId) {
        if (sessionId != null) {
            sessionLimits.remove(sessionId);
        }
    }

    void evictStaleSessions(long now) {
        int initialSize = sessionLimits.size();
        sessionLimits
                .entrySet()
                .removeIf(entry -> entry.getValue().isIdle(now, IDLE_EVICTION_THRESHOLD_NS));
        int evicted = initialSize - sessionLimits.size();
        if (evicted > 0) {
            log.info("Evicted {} stale WebSocket rate limit session entries", evicted);
        }
    }

    int getTrackedSessionCount() {
        return sessionLimits.size();
    }

    static final class SlidingWindowState {
        private final Queue<Long> timestamps = new ArrayDeque<>();
        private long lastAccessNano;

        SlidingWindowState(long createdNano) {
            this.lastAccessNano = createdNano;
        }

        public synchronized boolean tryAcquire(long now, int limit, long windowSizeNs) {
            this.lastAccessNano = now;
            while (!timestamps.isEmpty() && (now - timestamps.peek()) >= windowSizeNs) {
                timestamps.poll();
            }
            if (timestamps.size() < limit) {
                timestamps.offer(now);
                return true;
            }
            return false;
        }

        public synchronized boolean isIdle(long now, long idleThresholdNs) {
            return (now - lastAccessNano) > idleThresholdNs;
        }
    }
}
