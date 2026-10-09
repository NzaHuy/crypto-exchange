package com.cryptoexchange.gateway.websocket.registry;

/** Result of a stream unsubscription attempt on {@link WebSocketSubscriptionRegistry}. */
public enum UnsubscribeResult {
    SUCCESS,
    INVALID_STREAM,
    SESSION_NOT_FOUND
}
