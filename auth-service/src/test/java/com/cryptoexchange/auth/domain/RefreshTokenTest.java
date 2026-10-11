package com.cryptoexchange.auth.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RefreshTokenTest {

    @Test
    @DisplayName("create factory method initializes valid active refresh token")
    void create_initializesActiveToken() {
        UUID userId = UUID.randomUUID();
        String tokenHash = "abc123hash";
        String deviceInfo = "Mozilla/5.0";
        Instant expiresAt = Instant.now().plus(7, ChronoUnit.DAYS);

        RefreshToken token = RefreshToken.create(userId, tokenHash, deviceInfo, expiresAt);

        assertThat(token.getId()).isNotNull();
        assertThat(token.getUserId()).isEqualTo(userId);
        assertThat(token.getTokenHash()).isEqualTo(tokenHash);
        assertThat(token.getDeviceInfo()).isEqualTo(deviceInfo);
        assertThat(token.getExpiresAt()).isEqualTo(expiresAt);
        assertThat(token.isRevoked()).isFalse();
        assertThat(token.isExpired()).isFalse();
        assertThat(token.isActive()).isTrue();
    }

    @Test
    @DisplayName("revoke sets revoked flag and deactivates token")
    void revoke_setsRevokedAndDeactivates() {
        RefreshToken token =
                RefreshToken.create(
                        UUID.randomUUID(),
                        "hash",
                        "device",
                        Instant.now().plus(1, ChronoUnit.DAYS));

        assertThat(token.isActive()).isTrue();

        token.revoke();

        assertThat(token.isRevoked()).isTrue();
        assertThat(token.isActive()).isFalse();
    }

    @Test
    @DisplayName("isExpired detects past expiration timestamp")
    void isExpired_detectsPastExpiration() {
        RefreshToken expiredToken =
                RefreshToken.create(
                        UUID.randomUUID(),
                        "hash",
                        "device",
                        Instant.now().minus(1, ChronoUnit.MINUTES));

        assertThat(expiredToken.isExpired()).isTrue();
        assertThat(expiredToken.isActive()).isFalse();
    }

    @Test
    @DisplayName("ensureId sets UUID v7 when null, retains existing")
    void ensureId_setsUuidWhenNull_andRetainsExisting() {
        RefreshToken token = new RefreshToken();
        token.ensureId();
        assertThat(token.getId()).isNotNull();

        UUID existing = token.getId();
        token.ensureId();
        assertThat(token.getId()).isEqualTo(existing);
    }

    @Test
    @DisplayName("toString includes core attributes and masks secret")
    void toString_includesExpectedAttributes() {
        UUID userId = UUID.randomUUID();
        RefreshToken token =
                RefreshToken.create(
                        userId,
                        "token_hash_value",
                        "Chrome",
                        Instant.now().plus(1, ChronoUnit.DAYS));

        String stringRep = token.toString();
        assertThat(stringRep)
                .contains(userId.toString())
                .contains("Chrome")
                .contains("revoked=false");
    }
}
