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
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

/**
 * Entity tracking a single-use two-factor authentication login challenge bound to a temporary 2FA
 * JWT ({@code jti}), enforcing single-use consumption and bounded failed verification attempts.
 */
@Entity
@Table(name = "two_factor_challenges")
@EntityListeners(AuditingEntityListener.class)
public class TwoFactorChallenge {

    public static final int MAX_ATTEMPTS = 5;

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "jti", nullable = false, unique = true, updatable = false, length = 64)
    private String jti;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "attempts", nullable = false)
    private int attempts = 0;

    @Column(name = "used", nullable = false)
    private boolean used = false;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Protected no-arg constructor required by JPA specification. */
    protected TwoFactorChallenge() {}

    /**
     * Domain factory method creating a new pending 2FA login challenge.
     *
     * @param userId authenticated primary credential user ID
     * @param jti unique JWT ID bound to the temporary 2FA token
     * @param expiresAt challenge expiration timestamp
     * @return newly initialized TwoFactorChallenge
     */
    public static TwoFactorChallenge create(UUID userId, String jti, Instant expiresAt) {
        TwoFactorChallenge challenge = new TwoFactorChallenge();
        challenge.id = UuidCreator.getTimeOrderedEpoch();
        challenge.userId = userId;
        challenge.jti = jti;
        challenge.expiresAt = expiresAt;
        challenge.attempts = 0;
        challenge.used = false;
        return challenge;
    }

    @PrePersist
    public void ensureId() {
        if (this.id == null) {
            this.id = UuidCreator.getTimeOrderedEpoch();
        }
    }

    /**
     * Returns whether this challenge is still eligible for verification at the given instant.
     *
     * @param now current UTC instant
     * @return true if unused, unexpired, and below MAX_ATTEMPTS
     */
    public boolean isActionable(Instant now) {
        return !used && expiresAt.isAfter(now) && attempts < MAX_ATTEMPTS;
    }

    /** Increments failed verification attempts; caller must commit even on 401 termination. */
    public void recordFailedAttempt() {
        this.attempts++;
    }

    /** Marks this challenge as consumed upon successful second-factor verification. */
    public void markUsed() {
        this.used = true;
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getJti() {
        return jti;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public int getAttempts() {
        return attempts;
    }

    public boolean isUsed() {
        return used;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
