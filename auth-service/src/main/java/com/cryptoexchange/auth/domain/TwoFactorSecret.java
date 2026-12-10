package com.cryptoexchange.auth.domain;

import com.github.f4b6a3.uuid.UuidCreator;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

/**
 * Entity representing an encrypted two-factor authentication (TOTP) secret mapped to table
 * two_factor_secrets.
 */
@Entity
@Table(name = "two_factor_secrets")
@EntityListeners(AuditingEntityListener.class)
public class TwoFactorSecret {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "user_id", nullable = false, unique = true)
    private UUID userId;

    @Column(name = "secret_encrypted", nullable = false, length = 255)
    private String secretEncrypted;

    @Column(name = "enabled", nullable = false)
    private boolean enabled = false;

    @Column(name = "verified_at")
    private Instant verifiedAt;

    @Column(name = "last_used_step")
    private Long lastUsedStep;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Protected no-arg constructor required by JPA specification. */
    protected TwoFactorSecret() {}

    /** Full constructor for builder and internal instantiation. */
    public TwoFactorSecret(
            UUID id,
            UUID userId,
            String secretEncrypted,
            boolean enabled,
            Instant verifiedAt,
            Instant createdAt,
            Instant updatedAt) {
        this.id = id;
        this.userId = userId;
        this.secretEncrypted = secretEncrypted;
        this.enabled = enabled;
        this.verifiedAt = verifiedAt;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    /**
     * Domain factory method creating a new inactive two-factor secret entry for enrollment.
     *
     * @param userId user identity
     * @param secretEncrypted AES-GCM encrypted TOTP secret key
     * @return newly initialized TwoFactorSecret entity
     */
    public static TwoFactorSecret create(UUID userId, String secretEncrypted) {
        TwoFactorSecret secret = new TwoFactorSecret();
        secret.id = UuidCreator.getTimeOrderedEpoch();
        secret.userId = userId;
        secret.secretEncrypted = secretEncrypted;
        secret.enabled = false;
        return secret;
    }

    public static Builder builder() {
        return new Builder();
    }

    @PrePersist
    public void ensureId() {
        if (this.id == null) {
            this.id = UuidCreator.getTimeOrderedEpoch();
        }
    }

    /** Activates two-factor authentication upon initial successful TOTP code verification. */
    public void enable() {
        this.enabled = true;
        this.verifiedAt = Instant.now();
    }

    /**
     * Records the TOTP time-step consumed during a successful login verification to block replay
     * attacks within the same or earlier time steps.
     *
     * @param step TOTP 30-second time step index
     */
    public void recordUsedStep(long step) {
        this.lastUsedStep = step;
    }

    /**
     * Returns whether the given TOTP time-step has already been consumed or precedes the last
     * consumed time-step, indicating a replay attempt.
     *
     * @param step candidate TOTP 30-second time step index
     * @return true if the step is at or before {@code lastUsedStep}, false otherwise
     */
    public boolean isReplayedStep(long step) {
        return this.lastUsedStep != null && step <= this.lastUsedStep;
    }

    /**
     * Updates the encrypted secret for re-enrollment while remaining in unverified status.
     *
     * @param newSecretEncrypted new AES-GCM encrypted TOTP secret key
     */
    public void resetSecret(String newSecretEncrypted) {
        if (newSecretEncrypted == null || newSecretEncrypted.isBlank()) {
            throw new IllegalArgumentException("secretEncrypted must not be blank");
        }
        this.secretEncrypted = newSecretEncrypted;
        this.enabled = false;
        this.verifiedAt = null;
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getSecretEncrypted() {
        return secretEncrypted;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public Instant getVerifiedAt() {
        return verifiedAt;
    }

    public Long getLastUsedStep() {
        return lastUsedStep;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    @Override
    public String toString() {
        return "TwoFactorSecret[id="
                + id
                + ", userId="
                + userId
                + ", enabled="
                + enabled
                + ", verifiedAt="
                + verifiedAt
                + ", createdAt="
                + createdAt
                + "]";
    }

    /** Builder pattern implementation replacing Lombok @Builder. */
    public static class Builder {
        private UUID id;
        private UUID userId;
        private String secretEncrypted;
        private boolean enabled = false;
        private Instant verifiedAt;
        private Instant createdAt;
        private Instant updatedAt;

        public Builder id(UUID id) {
            this.id = id;
            return this;
        }

        public Builder userId(UUID userId) {
            this.userId = userId;
            return this;
        }

        public Builder secretEncrypted(String secretEncrypted) {
            this.secretEncrypted = secretEncrypted;
            return this;
        }

        public Builder enabled(boolean enabled) {
            this.enabled = enabled;
            return this;
        }

        public Builder verifiedAt(Instant verifiedAt) {
            this.verifiedAt = verifiedAt;
            return this;
        }

        public Builder createdAt(Instant createdAt) {
            this.createdAt = createdAt;
            return this;
        }

        public Builder updatedAt(Instant updatedAt) {
            this.updatedAt = updatedAt;
            return this;
        }

        public TwoFactorSecret build() {
            return new TwoFactorSecret(
                    id, userId, secretEncrypted, enabled, verifiedAt, createdAt, updatedAt);
        }
    }
}
