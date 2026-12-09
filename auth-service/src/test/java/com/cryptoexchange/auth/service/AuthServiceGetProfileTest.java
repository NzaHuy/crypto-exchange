package com.cryptoexchange.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.cryptoexchange.auth.config.TwoFactorProperties;
import com.cryptoexchange.auth.domain.User;
import com.cryptoexchange.auth.domain.UserRole;
import com.cryptoexchange.auth.dto.UserProfileResponse;
import com.cryptoexchange.auth.repository.BackupCodeRepository;
import com.cryptoexchange.auth.repository.RefreshTokenRepository;
import com.cryptoexchange.auth.repository.TwoFactorChallengeRepository;
import com.cryptoexchange.auth.repository.TwoFactorSecretRepository;
import com.cryptoexchange.auth.repository.UserRepository;
import com.cryptoexchange.auth.security.JwtTokenProvider;
import com.cryptoexchange.common.enums.ErrorCode;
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
class AuthServiceGetProfileTest {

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
    @DisplayName("Should return user profile with 2FA enabled when active and secret exists")
    void getProfile_withValidActiveUserAnd2FAEnabled_returnsProfileWith2FATrue() {
        UUID userId = UUID.randomUUID();
        Instant createdAt = Instant.now().minusSeconds(3600);
        User user =
                User.builder()
                        .id(userId)
                        .email("alice@crypto.local")
                        .username("alice_trader")
                        .passwordHash("hashed")
                        .role(UserRole.ROLE_USER)
                        .nickname("Alice T")
                        .emailVerified(true)
                        .enabled(true)
                        .createdAt(createdAt)
                        .build();

        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(twoFactorSecretRepository.existsByUserIdAndEnabledTrue(userId)).thenReturn(true);

        UserProfileResponse response = authService.getProfile(userId);

        assertThat(response).isNotNull();
        assertThat(response.id()).isEqualTo(userId);
        assertThat(response.email()).isEqualTo("alice@crypto.local");
        assertThat(response.username()).isEqualTo("alice_trader");
        assertThat(response.nickname()).isEqualTo("Alice T");
        assertThat(response.role()).isEqualTo(UserRole.ROLE_USER);
        assertThat(response.emailVerified()).isTrue();
        assertThat(response.twoFactorEnabled()).isTrue();
        assertThat(response.createdAt()).isEqualTo(createdAt);

        verify(userRepository).findById(userId);
        verify(twoFactorSecretRepository).existsByUserIdAndEnabledTrue(userId);
    }

    @Test
    @DisplayName(
            "Should return user profile with 2FA disabled and null nickname when inactive or absent")
    void getProfile_withValidActiveUserAnd2FADisabled_returnsProfileWith2FAFalseAndNullNickname() {
        UUID userId = UUID.randomUUID();
        Instant createdAt = Instant.now();
        User user =
                User.builder()
                        .id(userId)
                        .email("bob@crypto.local")
                        .username("bob_hodl")
                        .passwordHash("hashed")
                        .role(UserRole.ROLE_ADMIN)
                        .nickname(null)
                        .emailVerified(false)
                        .enabled(true)
                        .createdAt(createdAt)
                        .build();

        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(twoFactorSecretRepository.existsByUserIdAndEnabledTrue(userId)).thenReturn(false);

        UserProfileResponse response = authService.getProfile(userId);

        assertThat(response).isNotNull();
        assertThat(response.id()).isEqualTo(userId);
        assertThat(response.email()).isEqualTo("bob@crypto.local");
        assertThat(response.username()).isEqualTo("bob_hodl");
        assertThat(response.nickname()).isNull();
        assertThat(response.role()).isEqualTo(UserRole.ROLE_ADMIN);
        assertThat(response.emailVerified()).isFalse();
        assertThat(response.twoFactorEnabled()).isFalse();
        assertThat(response.createdAt()).isEqualTo(createdAt);
    }

    @Test
    @DisplayName("Should throw UnauthorizedException when userId is null")
    void getProfile_withNullUserId_throwsUnauthorizedException() {
        assertThatThrownBy(() -> authService.getProfile(null))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessage("Authentication required")
                .extracting(e -> ((UnauthorizedException) e).getErrorCode())
                .isEqualTo(ErrorCode.UNAUTHORIZED);

        verifyNoInteractions(userRepository);
        verifyNoInteractions(twoFactorSecretRepository);
    }

    @Test
    @DisplayName("Should throw UnauthorizedException when user does not exist in database")
    void getProfile_withNonExistentUser_throwsUnauthorizedException() {
        UUID userId = UUID.randomUUID();
        when(userRepository.findById(userId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authService.getProfile(userId))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessage("User account not found or inactive")
                .extracting(e -> ((UnauthorizedException) e).getErrorCode())
                .isEqualTo(ErrorCode.UNAUTHORIZED);

        verifyNoInteractions(twoFactorSecretRepository);
    }

    @Test
    @DisplayName("Should throw UnauthorizedException when user is disabled")
    void getProfile_withDisabledUser_throwsUnauthorizedException() {
        UUID userId = UUID.randomUUID();
        User disabledUser =
                User.builder()
                        .id(userId)
                        .email("disabled@crypto.local")
                        .username("disabled_user")
                        .passwordHash("hashed")
                        .enabled(false)
                        .build();

        when(userRepository.findById(userId)).thenReturn(Optional.of(disabledUser));

        assertThatThrownBy(() -> authService.getProfile(userId))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessage("User account not found or inactive")
                .extracting(e -> ((UnauthorizedException) e).getErrorCode())
                .isEqualTo(ErrorCode.UNAUTHORIZED);

        verifyNoInteractions(twoFactorSecretRepository);
    }

    @Test
    @DisplayName("Should throw UnauthorizedException when user is soft-deleted")
    void getProfile_withSoftDeletedUser_throwsUnauthorizedException() {
        UUID userId = UUID.randomUUID();
        User softDeletedUser =
                User.builder()
                        .id(userId)
                        .email("deleted@crypto.local")
                        .username("deleted_user")
                        .passwordHash("hashed")
                        .enabled(true)
                        .deletedAt(Instant.now().minusSeconds(10))
                        .build();

        when(userRepository.findById(userId)).thenReturn(Optional.of(softDeletedUser));

        assertThatThrownBy(() -> authService.getProfile(userId))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessage("User account not found or inactive")
                .extracting(e -> ((UnauthorizedException) e).getErrorCode())
                .isEqualTo(ErrorCode.UNAUTHORIZED);

        verifyNoInteractions(twoFactorSecretRepository);
    }
}
