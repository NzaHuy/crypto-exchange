package com.cryptoexchange.auth.domain;

import com.github.f4b6a3.uuid.UuidCreator;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

/** User entity representing an authenticated account identity mapped to table users. */
@Entity
@Table(name = "users")
@EntityListeners(AuditingEntityListener.class)
public class User {

    private static final int MAX_IP_LENGTH = 45;
    private static final int MAX_NICKNAME_LENGTH = 100;

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "email", nullable = false, unique = true, length = 255)
    private String email;

    @Column(name = "username", nullable = false, unique = true, length = 50)
    private String username;

    @Column(name = "password_hash", nullable = false, length = 255)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 20)
    private UserRole role = UserRole.ROLE_USER;

    @Column(name = "nickname", length = 100)
    private String nickname;

    @Column(name = "email_verified", nullable = false)
    private boolean emailVerified = false;

    @Column(name = "enabled", nullable = false)
    private boolean enabled = true;

    @Column(name = "last_login_at")
    private Instant lastLoginAt;

    @Column(name = "last_login_ip", length = 45)
    private String lastLoginIp;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Protected no-arg constructor required by JPA specification. */
    protected User() {}

    /** Full constructor for builder and internal instantiation. */
    public User(
            UUID id,
            String email,
            String username,
            String passwordHash,
            UserRole role,
            String nickname,
            boolean emailVerified,
            boolean enabled,
            Instant lastLoginAt,
            String lastLoginIp,
            Instant deletedAt,
            Instant createdAt,
            Instant updatedAt) {
        this.id = id;
        this.email = email;
        this.username = username;
        this.passwordHash = passwordHash;
        this.role = (role != null) ? role : UserRole.ROLE_USER;
        this.nickname = nickname;
        this.emailVerified = emailVerified;
        this.enabled = enabled;
        this.lastLoginAt = lastLoginAt;
        this.lastLoginIp = lastLoginIp;
        this.deletedAt = deletedAt;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    /**
     * Domain factory method encapsulating default registration state and invariants.
     *
     * @param email normalized lowercase email
     * @param username chosen display handle
     * @param passwordHash BCrypt hashed password
     * @return newly initialized User entity
     */
    public static User register(String email, String username, String passwordHash) {
        User user = new User();
        user.id = UuidCreator.getTimeOrderedEpoch();
        user.email = email;
        user.username = username;
        user.passwordHash = passwordHash;
        user.role = UserRole.ROLE_USER;
        user.emailVerified = false;
        user.enabled = true;
        return user;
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

    // --- Rich Domain Methods ---

    /**
     * Updates authentication audit metadata upon successful authentication.
     *
     * @param clientIp client IP address resolved from ingress
     */
    public void recordLogin(String clientIp) {
        this.lastLoginAt = Instant.now();
        this.lastLoginIp = sanitizeString(clientIp, MAX_IP_LENGTH);
    }

    /** Deactivates the user account, preventing subsequent logins. */
    public void deactivate() {
        this.enabled = false;
    }

    /** Activates the user account. */
    public void enable() {
        this.enabled = true;
    }

    /** Soft-deletes the user account, recording termination timestamp and disabling access. */
    public void softDelete() {
        this.deletedAt = Instant.now();
        this.enabled = false;
    }

    /** Marks the user's registered email address as verified. */
    public void verifyEmail() {
        this.emailVerified = true;
    }

    /**
     * Updates the user's mutable nickname, trimming whitespace and enforcing max length.
     *
     * @param nickname desired display handle, or null to clear
     */
    public void updateNickname(String nickname) {
        this.nickname = sanitizeString(nickname, MAX_NICKNAME_LENGTH);
    }

    /** Checks whether the account is active, enabled, and not soft-deleted. */
    public boolean isActive() {
        return this.enabled && this.deletedAt == null;
    }

    // --- Getters ---

    public UUID getId() {
        return id;
    }

    public String getEmail() {
        return email;
    }

    public String getUsername() {
        return username;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public UserRole getRole() {
        return role;
    }

    public String getNickname() {
        return nickname;
    }

    public boolean isEmailVerified() {
        return emailVerified;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public Instant getLastLoginAt() {
        return lastLoginAt;
    }

    public String getLastLoginIp() {
        return lastLoginIp;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    private static String sanitizeString(String value, int maxLength) {
        if (value != null && !value.isBlank()) {
            String trimmed = value.trim();
            return (trimmed.length() > maxLength) ? trimmed.substring(0, maxLength) : trimmed;
        }
        return null;
    }

    @Override
    public String toString() {
        return "User[id="
                + id
                + ", email="
                + email
                + ", username="
                + username
                + ", role="
                + role
                + ", emailVerified="
                + emailVerified
                + ", enabled="
                + enabled
                + ", createdAt="
                + createdAt
                + "]";
    }

    /** Clean, idiomatic builder pattern implementation replacing Lombok @Builder. */
    public static class Builder {
        private UUID id;
        private String email;
        private String username;
        private String passwordHash;
        private UserRole role = UserRole.ROLE_USER;
        private String nickname;
        private boolean emailVerified = false;
        private boolean enabled = true;
        private Instant lastLoginAt;
        private String lastLoginIp;
        private Instant deletedAt;
        private Instant createdAt;
        private Instant updatedAt;

        public Builder id(UUID id) {
            this.id = id;
            return this;
        }

        public Builder email(String email) {
            this.email = email;
            return this;
        }

        public Builder username(String username) {
            this.username = username;
            return this;
        }

        public Builder passwordHash(String passwordHash) {
            this.passwordHash = passwordHash;
            return this;
        }

        public Builder role(UserRole role) {
            this.role = role;
            return this;
        }

        public Builder nickname(String nickname) {
            this.nickname = nickname;
            return this;
        }

        public Builder emailVerified(boolean emailVerified) {
            this.emailVerified = emailVerified;
            return this;
        }

        public Builder enabled(boolean enabled) {
            this.enabled = enabled;
            return this;
        }

        public Builder lastLoginAt(Instant lastLoginAt) {
            this.lastLoginAt = lastLoginAt;
            return this;
        }

        public Builder lastLoginIp(String lastLoginIp) {
            this.lastLoginIp = lastLoginIp;
            return this;
        }

        public Builder deletedAt(Instant deletedAt) {
            this.deletedAt = deletedAt;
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

        public User build() {
            return new User(
                    id,
                    email,
                    username,
                    passwordHash,
                    role,
                    nickname,
                    emailVerified,
                    enabled,
                    lastLoginAt,
                    lastLoginIp,
                    deletedAt,
                    createdAt,
                    updatedAt);
        }
    }
}
