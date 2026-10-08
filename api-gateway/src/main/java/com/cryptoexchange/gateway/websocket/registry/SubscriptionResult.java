package com.cryptoexchange.gateway.websocket.registry;

/** Result of a stream subscription attempt on {@link WebSocketSubscriptionRegistry}. */
public enum SubscriptionResult {
    SUCCESS,
    UNAUTHORIZED,
    LIMIT_EXCEEDED,
    INVALID_STREAM,
    SESSION_NOT_FOUND;

    public boolean isSuccess() {
        return this == SUCCESS;
    }
}
