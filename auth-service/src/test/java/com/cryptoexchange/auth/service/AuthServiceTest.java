package com.cryptoexchange.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.auth.config.TwoFactorProperties;
import com.cryptoexchange.auth.domain.User;
import com.cryptoexchange.auth.domain.UserRole;
import com.cryptoexchange.auth.dto.LoginRequest;
import com.cryptoexchange.auth.dto.LoginResponse;
import com.cryptoexchange.auth.dto.RegisterRequest;
import com.cryptoexchange.auth.dto.UserResponse;
import com.cryptoexchange.auth.repository.BackupCodeRepository;
import com.cryptoexchange.auth.repository.RefreshTokenRepository;
import com.cryptoexchange.auth.repository.TwoFactorChallengeRepository;
import com.cryptoexchange.auth.repository.TwoFactorSecretRepository;
import com.cryptoexchange.auth.repository.UserRepository;
import com.cryptoexchange.auth.security.JwtTokenProvider;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.DuplicateResourceException;
import com.cryptoexchange.common.exception.UnauthorizedException;
import java.time.Instant;
import java.util.Optional;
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
    @Mock private RefreshTokenRepository refreshTokenRepository;
    @Mock private TwoFactorSecretRepository twoFactorSecretRepository;
    @Mock private TwoFactorChallengeRepository twoFactorChallengeRepository;
    @Mock private BackupCodeRepository backupCodeRepository;
    @Mock private TwoFactorEncryptionService twoFactorEncryptionService;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private JwtTokenProvider jwtTokenProvider;

    private AuthService authService;

    @BeforeEach
    void setUp() {
        authService =
                new AuthService(
                        userRepository,
                        refreshTokenRepository,
                        twoFactorSecretRepository,
                        twoFactorChallengeRepository,
                        backupCodeRepository,
                        twoFactorEncryptionService,
                        passwordEncoder,
                        jwtTokenProvider,
                        new TwoFactorProperties(null, "CryptoExchange"));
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
        when(userRepository.existsByUsernameIgnoreCase("alice_trader")).thenReturn(false);
        when(passwordEncoder.encode("SecurePass123")).thenReturn(encodedHash);

        User savedUser =
                new User(
                        generatedId,
                        "alice@crypto.local",
                        "alice_trader",
                        encodedHash,
                        UserRole.ROLE_USER,
                        null,
                        false,
                        true,
                        null,
                        null,
                        null,
                        now,
                        now);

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
        when(userRepository.existsByUsernameIgnoreCase("bob_trader")).thenReturn(false);
        when(passwordEncoder.encode("SecurePass123")).thenReturn(encodedHash);

        User savedUser =
                new User(
                        UUID.randomUUID(),
                        "bob@crypto.local",
                        "bob_trader",
                        encodedHash,
                        UserRole.ROLE_USER,
                        null,
                        false,
                        true,
                        null,
                        null,
                        null,
                        Instant.now(),
                        Instant.now());

        when(userRepository.save(any(User.class))).thenReturn(savedUser);

        UserResponse response = authService.register(request);

        assertThat(response.email()).isEqualTo("bob@crypto.local");
        assertThat(response.username()).isEqualTo("bob_trader");

        verify(userRepository).existsByEmail("bob@crypto.local");
        verify(userRepository).existsByUsernameIgnoreCase("bob_trader");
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
        when(userRepository.existsByUsernameIgnoreCase("alice_existing")).thenReturn(true);

        assertThatThrownBy(() -> authService.register(request))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessageContaining("username")
                .extracting(e -> ((DuplicateResourceException) e).getErrorCode())
                .isEqualTo(ErrorCode.USER_ALREADY_EXISTS);
    }

    @Test
    @DisplayName("Should throw DuplicateResourceException when username matches case-insensitively")
    void register_withCaseInsensitiveDuplicateUsername_throwsDuplicateResourceException() {
        RegisterRequest request =
                new RegisterRequest("new@crypto.local", "Alice_Trader", "SecurePass123");

        when(userRepository.existsByEmail("new@crypto.local")).thenReturn(false);
        when(userRepository.existsByUsernameIgnoreCase("Alice_Trader")).thenReturn(true);

        assertThatThrownBy(() -> authService.register(request))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessageContaining("username")
                .extracting(e -> ((DuplicateResourceException) e).getErrorCode())
                .isEqualTo(ErrorCode.USER_ALREADY_EXISTS);
    }

    @Test
    @DisplayName("Should successfully login, update audit fields, and return issued token pair")
    void login_withValidCredentials_updatesAuditAndReturnsTokens() {
        LoginRequest request = new LoginRequest("alice@crypto.local", "SecurePass123");
        String rawPassword = "SecurePass123";
        String encodedHash = "$2a$12$e8Y6bF1a5D...";
        UUID userId = UUID.randomUUID();

        User user =
                User.builder()
                        .id(userId)
                        .email("alice@crypto.local")
                        .username("alice_trader")
                        .passwordHash(encodedHash)
                        .role(UserRole.ROLE_USER)
                        .enabled(true)
                        .build();

        when(userRepository.findByEmail("alice@crypto.local")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches(rawPassword, encodedHash)).thenReturn(true);
        when(jwtTokenProvider.generateAccessToken(user)).thenReturn("mock.access.token");
        when(jwtTokenProvider.generateRefreshToken()).thenReturn("mock-refresh-token-opaque");
        when(jwtTokenProvider.hashToken("mock-refresh-token-opaque"))
                .thenReturn("abcdef1234567890hash");
        when(jwtTokenProvider.getRefreshTokenExpirationSeconds()).thenReturn(604800L);
        when(jwtTokenProvider.getAccessTokenExpirationSeconds()).thenReturn(900L);
        when(userRepository.save(any(User.class))).thenReturn(user);

        LoginResponse response =
                (LoginResponse) authService.login(request, "192.168.1.100", "Mozilla/5.0 Chrome");

        assertThat(response).isNotNull();
        assertThat(response.accessToken()).isEqualTo("mock.access.token");
        assertThat(response.refreshToken()).isEqualTo("mock-refresh-token-opaque");
        assertThat(response.expiresIn()).isEqualTo(900L);

        verify(userRepository)
                .save(
                        argThat(
                                u ->
                                        "192.168.1.100".equals(u.getLastLoginIp())
                                                && u.getLastLoginAt() != null));
        verify(refreshTokenRepository)
                .save(
                        argThat(
                                rt ->
                                        rt.getUserId().equals(userId)
                                                && rt.getTokenHash().equals("abcdef1234567890hash")
                                                && rt.getDeviceInfo().equals("Mozilla/5.0 Chrome")
                                                && !rt.isRevoked()));
    }

    @Test
    @DisplayName("Should throw UnauthorizedException when password does not match")
    void login_withInvalidPassword_throwsUnauthorizedException() {
        LoginRequest request = new LoginRequest("alice@crypto.local", "WrongPassword");
        User user =
                User.builder()
                        .id(UUID.randomUUID())
                        .email("alice@crypto.local")
                        .username("alice_trader")
                        .passwordHash("hashed")
                        .enabled(true)
                        .build();

        when(userRepository.findByEmail("alice@crypto.local")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("WrongPassword", "hashed")).thenReturn(false);

        assertThatThrownBy(() -> authService.login(request, "127.0.0.1", "Agent"))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessage("Invalid email or password")
                .extracting(e -> ((UnauthorizedException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_CREDENTIALS);

        verify(refreshTokenRepository, never()).save(any());
    }

    @Test
    @DisplayName(
            "Should throw UnauthorizedException and execute dummy password match when email is not found")
    void login_withUnknownEmail_throwsUnauthorizedException() {
        LoginRequest request = new LoginRequest("unknown@crypto.local", "SecurePass123");

        when(userRepository.findByEmail("unknown@crypto.local")).thenReturn(Optional.empty());
        when(passwordEncoder.matches(eq("SecurePass123"), anyString())).thenReturn(false);

        assertThatThrownBy(() -> authService.login(request, "127.0.0.1", "Agent"))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessage("Invalid email or password")
                .extracting(e -> ((UnauthorizedException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_CREDENTIALS);

        verify(passwordEncoder).matches(eq("SecurePass123"), anyString());
        verify(refreshTokenRepository, never()).save(any());
    }

    @Test
    @DisplayName(
            "Should truncate last_login_ip to 45 characters when client IP is excessively long")
    void login_withLongClientIp_truncatesIpTo45Characters() {
        LoginRequest request = new LoginRequest("alice@crypto.local", "SecurePass123");
        User user =
                User.builder()
                        .id(UUID.randomUUID())
                        .email("alice@crypto.local")
                        .username("alice_trader")
                        .passwordHash("hashed")
                        .enabled(true)
                        .build();

        String longIp =
                "2001:0db8:85a3:0000:0000:8a2e:0370:7334:extra:very:long:spoofed:ip:address";

        when(userRepository.findByEmail("alice@crypto.local")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("SecurePass123", "hashed")).thenReturn(true);
        when(jwtTokenProvider.generateAccessToken(user)).thenReturn("mock.access.token");
        when(jwtTokenProvider.generateRefreshToken()).thenReturn("mock-refresh-token");
        when(jwtTokenProvider.hashToken("mock-refresh-token")).thenReturn("hash");
        when(jwtTokenProvider.getRefreshTokenExpirationSeconds()).thenReturn(604800L);
        when(jwtTokenProvider.getAccessTokenExpirationSeconds()).thenReturn(900L);
        when(userRepository.save(any(User.class))).thenReturn(user);

        authService.login(request, longIp, "Agent");

        verify(userRepository)
                .save(
                        argThat(
                                u ->
                                        u.getLastLoginIp() != null
                                                && u.getLastLoginIp().length() == 45
                                                && longIp.startsWith(u.getLastLoginIp())));
    }

    @Test
    @DisplayName("Should throw UnauthorizedException when account is disabled")
    void login_withDisabledAccount_throwsUnauthorizedException() {
        LoginRequest request = new LoginRequest("disabled@crypto.local", "SecurePass123");
        User user =
                User.builder()
                        .id(UUID.randomUUID())
                        .email("disabled@crypto.local")
                        .username("disabled_user")
                        .passwordHash("hashed")
                        .enabled(false)
                        .build();

        when(userRepository.findByEmail("disabled@crypto.local")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("SecurePass123", "hashed")).thenReturn(true);

        assertThatThrownBy(() -> authService.login(request, "127.0.0.1", "Agent"))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessage("Invalid email or password")
                .extracting(e -> ((UnauthorizedException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_CREDENTIALS);

        verify(refreshTokenRepository, never()).save(any());
    }

    @Test
    @DisplayName("Should throw UnauthorizedException when account is soft-deleted")
    void login_withSoftDeletedAccount_throwsUnauthorizedException() {
        LoginRequest request = new LoginRequest("deleted@crypto.local", "SecurePass123");
        User user =
                User.builder()
                        .id(UUID.randomUUID())
                        .email("deleted@crypto.local")
                        .username("deleted_user")
                        .passwordHash("hashed")
                        .enabled(true)
                        .deletedAt(Instant.now())
                        .build();

        when(userRepository.findByEmail("deleted@crypto.local")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("SecurePass123", "hashed")).thenReturn(true);

        assertThatThrownBy(() -> authService.login(request, "127.0.0.1", "Agent"))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessage("Invalid email or password")
                .extracting(e -> ((UnauthorizedException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_CREDENTIALS);

        verify(refreshTokenRepository, never()).save(any());
    }
}
