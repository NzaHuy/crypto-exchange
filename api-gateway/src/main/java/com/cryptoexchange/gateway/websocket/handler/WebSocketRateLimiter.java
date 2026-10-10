package com.cryptoexchange.gateway.websocket.handler;

/** Enforces per-connection rate limiting on WebSocket control messages. */
public interface WebSocketRateLimiter {

    boolean tryAcquire(String sessionId);

    void releaseSession(String sessionId);
}
