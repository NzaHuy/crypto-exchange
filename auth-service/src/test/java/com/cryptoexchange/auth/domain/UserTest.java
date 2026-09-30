package com.cryptoexchange.auth.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class UserTest {

    @Test
    @DisplayName("register factory method creates valid user with default fields")
    void register_createsValidUserWithDefaults() {
        User user = User.register("alice@crypto.local", "alice_trader", "hashed_pwd");

        assertThat(user.getEmail()).isEqualTo("alice@crypto.local");
        assertThat(user.getUsername()).isEqualTo("alice_trader");
        assertThat(user.getPasswordHash()).isEqualTo("hashed_pwd");
        assertThat(user.getRole()).isEqualTo(UserRole.ROLE_USER);
        assertThat(user.isEmailVerified()).isFalse();
        assertThat(user.isEnabled()).isTrue();
        assertThat(user.getId()).isNotNull();
    }

    @Test
    @DisplayName("builder sets all fields and instantiates user correctly")
    void builder_setsAllFieldsCorrectly() {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();

        User user =
                User.builder()
                        .id(id)
                        .email("bob@crypto.local")
                        .username("bob_trader")
                        .passwordHash("hash123")
                        .role(UserRole.ROLE_ADMIN)
                        .nickname("Bobby")
                        .emailVerified(true)
                        .enabled(true)
                        .lastLoginAt(now)
                        .lastLoginIp("127.0.0.1")
                        .deletedAt(now)
                        .createdAt(now)
                        .updatedAt(now)
                        .build();

        assertThat(user.getId()).isEqualTo(id);
        assertThat(user.getEmail()).isEqualTo("bob@crypto.local");
        assertThat(user.getUsername()).isEqualTo("bob_trader");
        assertThat(user.getPasswordHash()).isEqualTo("hash123");
        assertThat(user.getRole()).isEqualTo(UserRole.ROLE_ADMIN);
        assertThat(user.getNickname()).isEqualTo("Bobby");
        assertThat(user.isEmailVerified()).isTrue();
        assertThat(user.isEnabled()).isTrue();
        assertThat(user.getLastLoginAt()).isEqualTo(now);
        assertThat(user.getLastLoginIp()).isEqualTo("127.0.0.1");
        assertThat(user.getDeletedAt()).isEqualTo(now);
        assertThat(user.getCreatedAt()).isEqualTo(now);
        assertThat(user.getUpdatedAt()).isEqualTo(now);
    }

    @Test
    @DisplayName("setters modify entity state as expected")
    void setters_modifyStateCorrectly() {
        User user = new User();
        user.setEmail("test@crypto.local");
        user.setUsername("test_user");
        user.setPasswordHash("new_hash");
        user.setRole(UserRole.ROLE_ADMIN);
        user.setNickname("Tester");
        user.setEmailVerified(true);
        user.setEnabled(false);
        Instant now = Instant.now();
        user.setLastLoginAt(now);
        user.setLastLoginIp("10.0.0.1");
        user.setDeletedAt(now);

        assertThat(user.getEmail()).isEqualTo("test@crypto.local");
        assertThat(user.getUsername()).isEqualTo("test_user");
        assertThat(user.getPasswordHash()).isEqualTo("new_hash");
        assertThat(user.getRole()).isEqualTo(UserRole.ROLE_ADMIN);
        assertThat(user.getNickname()).isEqualTo("Tester");
        assertThat(user.isEmailVerified()).isTrue();
        assertThat(user.isEnabled()).isFalse();
        assertThat(user.getLastLoginAt()).isEqualTo(now);
        assertThat(user.getLastLoginIp()).isEqualTo("10.0.0.1");
        assertThat(user.getDeletedAt()).isEqualTo(now);
    }

    @Test
    @DisplayName("ensureId sets UUID v7 when id is null, and retains existing id")
    void ensureId_setsUuidWhenNull_andRetainsExisting() {
        User user = new User();
        user.ensureId();
        assertThat(user.getId()).isNotNull();

        UUID existing = user.getId();
        user.ensureId();
        assertThat(user.getId()).isEqualTo(existing);
    }

    @Test
    @DisplayName("toString masks passwordHash to prevent log leaks")
    void toString_masksPasswordHash() {
        User user = User.register("alice@crypto.local", "alice_trader", "super_secret_hash");
        String stringRep = user.toString();

        assertThat(stringRep)
                .contains("alice@crypto.local")
                .contains("alice_trader")
                .doesNotContain("super_secret_hash");
    }
}
