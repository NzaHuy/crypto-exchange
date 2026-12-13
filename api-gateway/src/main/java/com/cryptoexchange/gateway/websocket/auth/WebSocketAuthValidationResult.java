package com.cryptoexchange.gateway.websocket.auth;

import java.time.Instant;
import java.util.Objects;

/**
 * Outcome of validating a JWT access token submitted in a WebSocket {@code AUTH} control message.
 */
public sealed interface WebSocketAuthValidationResult {

    /** Token is valid and carries the authenticated user identity and expiration timestamp. */
    record Valid(String userId, Instant expiresAt) implements WebSocketAuthValidationResult {
        public Valid {
            Objects.requireNonNull(userId, "userId must not be null");
            if (userId.isBlank()) {
                throw new IllegalArgumentException("userId must not be blank");
            }
            Objects.requireNonNull(expiresAt, "expiresAt must not be null");
        }
    }

    /** Token signature and claims were structurally valid, but the token has expired. */
    record Expired() implements WebSocketAuthValidationResult {}

    /** Token is missing, malformed, forged, or violates required claims. */
    record Invalid() implements WebSocketAuthValidationResult {}
}
