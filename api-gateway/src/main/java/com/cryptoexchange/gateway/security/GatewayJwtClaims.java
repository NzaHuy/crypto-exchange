package com.cryptoexchange.gateway.security;

import java.time.Instant;
import java.util.Objects;

/**
 * Immutable domain representation of verified claims extracted from an RS256 JWT access token.
 *
 * @param userId unique identifier of the authenticated user
 * @param role authorization role of the authenticated user (e.g. ROLE_USER, ROLE_ADMIN)
 * @param expiresAt expiration instant extracted from the JWT {@code exp} claim
 */
public record GatewayJwtClaims(String userId, String role, Instant expiresAt) {

    public GatewayJwtClaims {
        Objects.requireNonNull(userId, "userId must not be null");
        if (userId.isBlank()) {
            throw new IllegalArgumentException("userId must not be blank");
        }
        Objects.requireNonNull(role, "role must not be null");
        if (role.isBlank()) {
            throw new IllegalArgumentException("role must not be blank");
        }
        Objects.requireNonNull(expiresAt, "expiresAt must not be null");
    }
}
