package com.cryptoexchange.gateway.websocket.auth;

/** Validates authentication tokens provided in WebSocket AUTH control messages. */
public interface WebSocketTokenValidator {
    WebSocketAuthValidationResult validate(String token);
}
