package com.cryptoexchange.gateway.websocket.handler;

import com.cryptoexchange.gateway.websocket.config.GatewayWebSocketProperties;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.springframework.stereotype.Component;

/** Default in-memory implementation of WebSocketRateLimiter. */
@Component
public class DefaultWebSocketRateLimiter implements WebSocketRateLimiter {

    private final int maxMessagesPerSecond;
    private final ConcurrentMap<String, RateLimitState> sessionLimits = new ConcurrentHashMap<>();

    public DefaultWebSocketRateLimiter(GatewayWebSocketProperties properties) {
        this.maxMessagesPerSecond =
                properties != null ? properties.maxControlMessagesPerSecond() : 5;
    }

    @Override
    public boolean tryAcquire(String sessionId) {
        long currentSecond = Instant.now().getEpochSecond();
        RateLimitState state =
                sessionLimits.compute(
                        sessionId,
                        (id, existing) -> {
                            if (existing == null || existing.second != currentSecond) {
                                return new RateLimitState(currentSecond, 1);
                            }
                            return new RateLimitState(currentSecond, existing.count + 1);
                        });
        return state.count <= maxMessagesPerSecond;
    }

    @Override
    public void releaseSession(String sessionId) {
        sessionLimits.remove(sessionId);
    }

    private record RateLimitState(long second, int count) {}
}
