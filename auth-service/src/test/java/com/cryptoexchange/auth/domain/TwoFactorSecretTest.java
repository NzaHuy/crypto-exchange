package com.cryptoexchange.auth.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TwoFactorSecretTest {

    @Test
    @DisplayName("create factory method initializes inactive TwoFactorSecret")
    void create_initializesInactiveSecret() {
        UUID userId = UUID.randomUUID();
        String encryptedPayload = "enc_data_12345";

        TwoFactorSecret secret = TwoFactorSecret.create(userId, encryptedPayload);

        assertThat(secret.getId()).isNotNull();
        assertThat(secret.getUserId()).isEqualTo(userId);
        assertThat(secret.getSecretEncrypted()).isEqualTo(encryptedPayload);
        assertThat(secret.isEnabled()).isFalse();
        assertThat(secret.getVerifiedAt()).isNull();
    }

    @Test
    @DisplayName("enable marks secret as enabled and sets verifiedAt timestamp")
    void enable_setsEnabledAndVerifiedAt() {
        UUID userId = UUID.randomUUID();
        TwoFactorSecret secret = TwoFactorSecret.create(userId, "enc_secret");

        assertThat(secret.isEnabled()).isFalse();
        assertThat(secret.getVerifiedAt()).isNull();

        secret.enable();

        assertThat(secret.isEnabled()).isTrue();
        assertThat(secret.getVerifiedAt()).isNotNull();
    }

    @Test
    @DisplayName("isReplayedStep detects steps at or below lastUsedStep")
    void isReplayedStep_checksLastUsedStep() {
        TwoFactorSecret secret = TwoFactorSecret.create(UUID.randomUUID(), "enc_secret");

        assertThat(secret.isReplayedStep(100L)).isFalse();

        secret.recordUsedStep(100L);

        assertThat(secret.isReplayedStep(99L)).isTrue();
        assertThat(secret.isReplayedStep(100L)).isTrue();
        assertThat(secret.isReplayedStep(101L)).isFalse();
    }

    @Test
    @DisplayName("ensureId sets UUID v7 when null, retains existing")
    void ensureId_setsUuidWhenNull_andRetainsExisting() {
        TwoFactorSecret secret = new TwoFactorSecret();
        secret.ensureId();
        assertThat(secret.getId()).isNotNull();

        UUID existing = secret.getId();
        secret.ensureId();
        assertThat(secret.getId()).isEqualTo(existing);
    }

    @Test
    @DisplayName("builder correctly builds complete TwoFactorSecret entity")
    void builder_constructsValidEntity() {
        UUID id = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Instant now = Instant.now();

        TwoFactorSecret secret =
                TwoFactorSecret.builder()
                        .id(id)
                        .userId(userId)
                        .secretEncrypted("enc_key")
                        .enabled(true)
                        .verifiedAt(now)
                        .createdAt(now)
                        .updatedAt(now)
                        .build();

        assertThat(secret.getId()).isEqualTo(id);
        assertThat(secret.getUserId()).isEqualTo(userId);
        assertThat(secret.getSecretEncrypted()).isEqualTo("enc_key");
        assertThat(secret.isEnabled()).isTrue();
        assertThat(secret.getVerifiedAt()).isEqualTo(now);
        assertThat(secret.getCreatedAt()).isEqualTo(now);
        assertThat(secret.getUpdatedAt()).isEqualTo(now);
    }

    @Test
    @DisplayName("toString masks secretEncrypted and includes non-sensitive fields")
    void toString_masksEncryptedSecret() {
        UUID userId = UUID.randomUUID();
        TwoFactorSecret secret = TwoFactorSecret.create(userId, "super_sensitive_secret");

        String str = secret.toString();

        assertThat(str).contains(userId.toString());
        assertThat(str).contains("enabled=false");
        assertThat(str).doesNotContain("super_sensitive_secret");
    }
}
