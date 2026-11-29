package com.cryptoexchange.auth.domain;

import com.github.f4b6a3.uuid.UuidCreator;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

/**
 * Entity representing a single-use backup recovery code for two-factor authentication mapped to
 * table backup_codes.
 */
@Entity
@Table(name = "backup_codes")
@EntityListeners(AuditingEntityListener.class)
public class BackupCode {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "code_hash", nullable = false, length = 255)
    private String codeHash;

    @Column(name = "used", nullable = false)
    private boolean used = false;

    @Column(name = "used_at")
    private Instant usedAt;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Protected no-arg constructor required by JPA specification. */
    protected BackupCode() {}

    /** Full constructor for domain instantiation. */
    public BackupCode(
            UUID id,
            UUID userId,
            String codeHash,
            boolean used,
            Instant usedAt,
            Instant createdAt) {
        this.id = id;
        this.userId = userId;
        this.codeHash = codeHash;
        this.used = used;
        this.usedAt = usedAt;
        this.createdAt = createdAt;
    }

    /**
     * Domain factory method creating a new unused backup code entry for 2FA enrollment.
     *
     * @param userId user identity
     * @param codeHash BCrypt hash of the normalized backup code
     * @return newly initialized BackupCode entity
     */
    public static BackupCode create(UUID userId, String codeHash) {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(codeHash, "codeHash must not be null");

        BackupCode code = new BackupCode();
        code.id = UuidCreator.getTimeOrderedEpoch();
        code.userId = userId;
        code.codeHash = codeHash;
        code.used = false;
        return code;
    }

    @PrePersist
    public void ensureId() {
        if (this.id == null) {
            this.id = UuidCreator.getTimeOrderedEpoch();
        }
    }

    /**
     * Marks this backup code as consumed upon successful authentication verification.
     *
     * @param timestamp consumption timestamp
     */
    public void markUsed(Instant timestamp) {
        this.used = true;
        this.usedAt = timestamp != null ? timestamp : Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getCodeHash() {
        return codeHash;
    }

    public boolean isUsed() {
        return used;
    }

    public Instant getUsedAt() {
        return usedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    @Override
    public String toString() {
        return "BackupCode[id="
                + id
                + ", userId="
                + userId
                + ", used="
                + used
                + ", usedAt="
                + usedAt
                + ", createdAt="
                + createdAt
                + "]";
    }
}
