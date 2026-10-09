package com.cryptoexchange.gateway.websocket.handler;

import com.cryptoexchange.gateway.websocket.config.GatewayWebSocketProperties;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.springframework.stereotype.Component;

/**
 * Default in-memory implementation of WebSocketRateLimiter using a sliding window algorithm over a
 * rolling 1000-millisecond duration to prevent boundary burst loopholes.
 */
@Component
public class DefaultWebSocketRateLimiter implements WebSocketRateLimiter {

    private static final long WINDOW_SIZE_MS = 1000L;

    private final int maxMessagesPerSecond;
    private final ConcurrentMap<String, SlidingWindowState> sessionLimits =
            new ConcurrentHashMap<>();

    public DefaultWebSocketRateLimiter(GatewayWebSocketProperties properties) {
        this.maxMessagesPerSecond =
                properties != null
                        ? properties.maxControlMessagesPerSecond()
                        : GatewayWebSocketProperties.DEFAULT_MAX_CONTROL_MESSAGES_PER_SECOND;
    }

    @Override
    public boolean tryAcquire(String sessionId) {
        if (sessionId == null) {
            return false;
        }
        long now = System.currentTimeMillis();
        SlidingWindowState state =
                sessionLimits.computeIfAbsent(sessionId, id -> new SlidingWindowState());
        return state.tryAcquire(now, maxMessagesPerSecond, WINDOW_SIZE_MS);
    }

    @Override
    public void releaseSession(String sessionId) {
        if (sessionId != null) {
            sessionLimits.remove(sessionId);
        }
    }

    private static final class SlidingWindowState {
        private final Queue<Long> timestamps = new ArrayDeque<>();

        public synchronized boolean tryAcquire(long now, int limit, long windowSizeMs) {
            long cutoff = now - windowSizeMs;
            while (!timestamps.isEmpty() && timestamps.peek() <= cutoff) {
                timestamps.poll();
            }
            if (timestamps.size() < limit) {
                timestamps.offer(now);
                return true;
            }
            return false;
        }
    }
}
