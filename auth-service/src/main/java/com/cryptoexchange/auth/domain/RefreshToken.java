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

/** Entity representing a persistent refresh token session mapped to table refresh_tokens. */
@Entity
@Table(name = "refresh_tokens")
@EntityListeners(AuditingEntityListener.class)
public class RefreshToken {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "token_hash", nullable = false, unique = true, length = 255)
    private String tokenHash;

    @Column(name = "device_info", length = 255)
    private String deviceInfo;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "revoked", nullable = false)
    private boolean revoked = false;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Protected no-arg constructor required by JPA specification. */
    protected RefreshToken() {}

    public RefreshToken(
            UUID id,
            UUID userId,
            String tokenHash,
            String deviceInfo,
            Instant expiresAt,
            boolean revoked,
            Instant createdAt) {
        this.id = id;
        this.userId = userId;
        this.tokenHash = tokenHash;
        this.deviceInfo = deviceInfo;
        this.expiresAt = expiresAt;
        this.revoked = revoked;
        this.createdAt = createdAt;
    }

    /**
     * Domain factory method creating a new active refresh token entry.
     *
     * @param userId user identity
     * @param tokenHash SHA-256 hash of the refresh token
     * @param deviceInfo user agent or client device summary
     * @param expiresAt token expiration timestamp
     * @return newly initialized RefreshToken entity
     */
    public static RefreshToken create(
            UUID userId, String tokenHash, String deviceInfo, Instant expiresAt) {
        RefreshToken token = new RefreshToken();
        token.id = UuidCreator.getTimeOrderedEpoch();
        token.userId = userId;
        token.tokenHash = tokenHash;
        token.deviceInfo = deviceInfo;
        token.expiresAt = expiresAt;
        token.revoked = false;
        return token;
    }

    @PrePersist
    public void ensureId() {
        if (this.id == null) {
            this.id = UuidCreator.getTimeOrderedEpoch();
        }
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getTokenHash() {
        return tokenHash;
    }

    public String getDeviceInfo() {
        return deviceInfo;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public boolean isRevoked() {
        return revoked;
    }

    public void setRevoked(boolean revoked) {
        this.revoked = revoked;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    @Override
    public String toString() {
        return "RefreshToken[id="
                + id
                + ", userId="
                + userId
                + ", deviceInfo="
                + deviceInfo
                + ", expiresAt="
                + expiresAt
                + ", revoked="
                + revoked
                + "]";
    }
}
