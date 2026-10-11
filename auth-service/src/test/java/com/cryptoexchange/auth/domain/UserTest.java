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
    @DisplayName("rich domain methods modify entity state correctly")
    void richDomainMethods_modifyStateCorrectly() {
        User user = User.register("test@crypto.local", "test_user", "new_hash");

        assertThat(user.isActive()).isTrue();

        user.updateNickname("  Tester  ");
        assertThat(user.getNickname()).isEqualTo("Tester");

        user.updateNickname("   ");
        assertThat(user.getNickname()).isNull();

        String longNickname = "a".repeat(150);
        user.updateNickname(longNickname);
        assertThat(user.getNickname()).hasSize(100);

        user.verifyEmail();
        assertThat(user.isEmailVerified()).isTrue();

        user.deactivate();
        assertThat(user.isEnabled()).isFalse();
        assertThat(user.isActive()).isFalse();

        user.enable();
        assertThat(user.isEnabled()).isTrue();
        assertThat(user.isActive()).isTrue();

        user.softDelete();
        assertThat(user.getDeletedAt()).isNotNull();
        assertThat(user.isEnabled()).isFalse();
        assertThat(user.isActive()).isFalse();

        user.recordLogin("  192.168.1.1  ");
        assertThat(user.getLastLoginAt()).isNotNull();
        assertThat(user.getLastLoginIp()).isEqualTo("192.168.1.1");

        user.recordLogin("   ");
        assertThat(user.getLastLoginIp()).isNull();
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
