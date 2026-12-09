package com.cryptoexchange.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.cryptoexchange.auth.config.TwoFactorProperties;
import com.cryptoexchange.auth.domain.User;
import com.cryptoexchange.auth.domain.UserRole;
import com.cryptoexchange.auth.dto.UpdateProfileRequest;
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
class AuthServicePatchProfileTest {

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
    @DisplayName(
            "Should successfully update nickname, save user, and return fresh profile with 2FA status")
    void updateProfile_withValidActiveUser_updatesNicknameAndReturnsProfile() {
        UUID userId = UUID.randomUUID();
        Instant createdAt = Instant.now().minusSeconds(7200);
        User user =
                User.builder()
                        .id(userId)
                        .email("alice@crypto.local")
                        .username("alice_trader")
                        .passwordHash("hashed")
                        .role(UserRole.ROLE_USER)
                        .nickname("OldNick")
                        .emailVerified(true)
                        .enabled(true)
                        .createdAt(createdAt)
                        .build();

        UpdateProfileRequest request = new UpdateProfileRequest("NewNick");

        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(twoFactorSecretRepository.existsByUserIdAndEnabledTrue(userId)).thenReturn(true);
        when(userRepository.save(user)).thenReturn(user);

        UserProfileResponse response = authService.updateProfile(userId, request);

        assertThat(response).isNotNull();
        assertThat(response.id()).isEqualTo(userId);
        assertThat(response.nickname()).isEqualTo("NewNick");
        assertThat(response.twoFactorEnabled()).isTrue();
        assertThat(user.getNickname()).isEqualTo("NewNick");

        verify(userRepository).findById(userId);
        verify(userRepository).save(user);
        verify(twoFactorSecretRepository).existsByUserIdAndEnabledTrue(userId);
    }

    @Test
    @DisplayName("Should throw UnauthorizedException when userId is null")
    void updateProfile_withNullUserId_throwsUnauthorizedException() {
        UpdateProfileRequest request = new UpdateProfileRequest("NewNick");

        assertThatThrownBy(() -> authService.updateProfile(null, request))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessage("Authentication required")
                .extracting(e -> ((UnauthorizedException) e).getErrorCode())
                .isEqualTo(ErrorCode.UNAUTHORIZED);

        verifyNoInteractions(userRepository);
        verifyNoInteractions(twoFactorSecretRepository);
    }

    @Test
    @DisplayName("Should throw NullPointerException when request is null")
    void updateProfile_withNullRequest_throwsNullPointerException() {
        UUID userId = UUID.randomUUID();

        assertThatThrownBy(() -> authService.updateProfile(userId, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("Update profile request must not be null");

        verifyNoInteractions(userRepository);
        verifyNoInteractions(twoFactorSecretRepository);
    }

    @Test
    @DisplayName("Should throw UnauthorizedException when user does not exist in database")
    void updateProfile_withNonExistentUser_throwsUnauthorizedException() {
        UUID userId = UUID.randomUUID();
        UpdateProfileRequest request = new UpdateProfileRequest("NewNick");
        when(userRepository.findById(userId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authService.updateProfile(userId, request))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessage("User account not found or inactive")
                .extracting(e -> ((UnauthorizedException) e).getErrorCode())
                .isEqualTo(ErrorCode.UNAUTHORIZED);

        verifyNoInteractions(twoFactorSecretRepository);
    }

    @Test
    @DisplayName("Should throw UnauthorizedException when user is disabled")
    void updateProfile_withDisabledUser_throwsUnauthorizedException() {
        UUID userId = UUID.randomUUID();
        UpdateProfileRequest request = new UpdateProfileRequest("NewNick");
        User disabledUser =
                User.builder()
                        .id(userId)
                        .email("disabled@crypto.local")
                        .username("disabled_user")
                        .passwordHash("hashed")
                        .enabled(false)
                        .build();

        when(userRepository.findById(userId)).thenReturn(Optional.of(disabledUser));

        assertThatThrownBy(() -> authService.updateProfile(userId, request))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessage("User account not found or inactive")
                .extracting(e -> ((UnauthorizedException) e).getErrorCode())
                .isEqualTo(ErrorCode.UNAUTHORIZED);

        verifyNoInteractions(twoFactorSecretRepository);
    }

    @Test
    @DisplayName("Should throw UnauthorizedException when user is soft-deleted")
    void updateProfile_withSoftDeletedUser_throwsUnauthorizedException() {
        UUID userId = UUID.randomUUID();
        UpdateProfileRequest request = new UpdateProfileRequest("NewNick");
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

        assertThatThrownBy(() -> authService.updateProfile(userId, request))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessage("User account not found or inactive")
                .extracting(e -> ((UnauthorizedException) e).getErrorCode())
                .isEqualTo(ErrorCode.UNAUTHORIZED);

        verifyNoInteractions(twoFactorSecretRepository);
    }
}
