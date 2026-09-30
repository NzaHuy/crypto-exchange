package com.cryptoexchange.gateway.websocket.auth;

import java.util.Optional;

/** Validates authentication tokens provided in WebSocket AUTH control messages. */
public interface WebSocketTokenValidator {
    Optional<String> validateAndExtractUserId(String token);
}
