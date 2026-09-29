package com.cryptoexchange.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.auth.domain.User;
import com.cryptoexchange.auth.domain.UserRole;
import com.cryptoexchange.auth.dto.RegisterRequest;
import com.cryptoexchange.auth.dto.UserResponse;
import com.cryptoexchange.auth.repository.UserRepository;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.DuplicateResourceException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock private UserRepository userRepository;

    @Mock private PasswordEncoder passwordEncoder;

    private AuthService authService;

    @BeforeEach
    void setUp() {
        authService = new AuthServiceImpl(userRepository, passwordEncoder);
    }

    @Test
    @DisplayName("Should successfully register user, hash password, and return user response")
    void register_withValidRequest_hashesPasswordAndSavesUser() {
        RegisterRequest request =
                new RegisterRequest("alice@crypto.local", "alice_trader", "SecurePass123");
        String encodedHash = "$2a$12$e8Y6bF1a5D...";
        UUID generatedId = UUID.randomUUID();
        Instant now = Instant.now();

        when(userRepository.existsByEmail("alice@crypto.local")).thenReturn(false);
        when(userRepository.existsByUsername("alice_trader")).thenReturn(false);
        when(passwordEncoder.encode("SecurePass123")).thenReturn(encodedHash);

        User savedUser =
                User.builder()
                        .id(generatedId)
                        .email("alice@crypto.local")
                        .username("alice_trader")
                        .passwordHash(encodedHash)
                        .role(UserRole.ROLE_USER)
                        .emailVerified(false)
                        .enabled(true)
                        .createdAt(now)
                        .updatedAt(now)
                        .build();

        when(userRepository.save(any(User.class))).thenReturn(savedUser);

        UserResponse response = authService.register(request);

        assertThat(response).isNotNull();
        assertThat(response.id()).isEqualTo(generatedId);
        assertThat(response.email()).isEqualTo("alice@crypto.local");
        assertThat(response.username()).isEqualTo("alice_trader");
        assertThat(response.role()).isEqualTo("ROLE_USER");
        assertThat(response.emailVerified()).isFalse();
        assertThat(response.createdAt()).isEqualTo(now);

        verify(passwordEncoder).encode("SecurePass123");
        verify(userRepository)
                .save(
                        argThat(
                                u ->
                                        u.getEmail().equals("alice@crypto.local")
                                                && u.getUsername().equals("alice_trader")
                                                && u.getPasswordHash().equals(encodedHash)
                                                && u.getRole() == UserRole.ROLE_USER));
    }

    @Test
    @DisplayName("Should trim and lowercase email when saving")
    void register_normalizesEmailAndUsername() {
        RegisterRequest request =
                new RegisterRequest("  BOB@Crypto.LOCAL  ", "  bob_trader  ", "SecurePass123");
        String encodedHash = "$2a$12$hash...";

        when(userRepository.existsByEmail("bob@crypto.local")).thenReturn(false);
        when(userRepository.existsByUsername("bob_trader")).thenReturn(false);
        when(passwordEncoder.encode("SecurePass123")).thenReturn(encodedHash);

        User savedUser =
                User.builder()
                        .id(UUID.randomUUID())
                        .email("bob@crypto.local")
                        .username("bob_trader")
                        .passwordHash(encodedHash)
                        .role(UserRole.ROLE_USER)
                        .createdAt(Instant.now())
                        .updatedAt(Instant.now())
                        .build();

        when(userRepository.save(any(User.class))).thenReturn(savedUser);

        UserResponse response = authService.register(request);

        assertThat(response.email()).isEqualTo("bob@crypto.local");
        assertThat(response.username()).isEqualTo("bob_trader");

        verify(userRepository).existsByEmail("bob@crypto.local");
        verify(userRepository).existsByUsername("bob_trader");
    }

    @Test
    @DisplayName("Should throw DuplicateResourceException when email already exists")
    void register_withDuplicateEmail_throwsDuplicateResourceException() {
        RegisterRequest request =
                new RegisterRequest("alice@crypto.local", "alice_new", "SecurePass123");

        when(userRepository.existsByEmail("alice@crypto.local")).thenReturn(true);

        assertThatThrownBy(() -> authService.register(request))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessageContaining("email")
                .extracting(e -> ((DuplicateResourceException) e).getErrorCode())
                .isEqualTo(ErrorCode.USER_ALREADY_EXISTS);
    }

    @Test
    @DisplayName("Should throw DuplicateResourceException when username already exists")
    void register_withDuplicateUsername_throwsDuplicateResourceException() {
        RegisterRequest request =
                new RegisterRequest("new@crypto.local", "alice_existing", "SecurePass123");

        when(userRepository.existsByEmail("new@crypto.local")).thenReturn(false);
        when(userRepository.existsByUsername("alice_existing")).thenReturn(true);

        assertThatThrownBy(() -> authService.register(request))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessageContaining("username")
                .extracting(e -> ((DuplicateResourceException) e).getErrorCode())
                .isEqualTo(ErrorCode.USER_ALREADY_EXISTS);
    }
}
