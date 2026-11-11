package com.cryptoexchange.gateway.security;

import java.util.Objects;
import java.util.UUID;

/**
 * Immutable domain representation of verified claims extracted from an RS256 JWT access token.
 *
 * @param userId unique identifier of the authenticated user
 * @param role authorization role of the authenticated user (e.g. ROLE_USER, ROLE_ADMIN)
 */
public record GatewayJwtClaims(UUID userId, String role) {

    public GatewayJwtClaims {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(role, "role must not be null");
        if (role.isBlank()) {
            throw new IllegalArgumentException("role must not be blank");
        }
    }
}
