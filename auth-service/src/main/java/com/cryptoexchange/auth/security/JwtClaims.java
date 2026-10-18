package com.cryptoexchange.auth.security;

import com.cryptoexchange.auth.domain.UserRole;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Sanitized, immutable domain representation of verified claims extracted from an RS256 access
 * token.
 *
 * @param userId unique identifier of the authenticated user
 * @param role authorization role of the authenticated user
 * @param jti unique JWT token identifier for distributed tracing and revocation
 * @param expiresAt token expiration timestamp
 */
public record JwtClaims(UUID userId, UserRole role, String jti, Instant expiresAt) {

    public JwtClaims {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(role, "role must not be null");
        Objects.requireNonNull(jti, "jti must not be null");
        Objects.requireNonNull(expiresAt, "expiresAt must not be null");
    }
}
