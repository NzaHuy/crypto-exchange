package com.cryptoexchange.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.auth.config.TwoFactorProperties;
import com.cryptoexchange.auth.domain.BackupCode;
import com.cryptoexchange.auth.domain.TwoFactorSecret;
import com.cryptoexchange.auth.domain.User;
import com.cryptoexchange.auth.dto.TwoFactorSetupResponse;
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
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
@DisplayName("AuthService.setup2fa Unit Tests")
class AuthService2faSetupTest {

    @Mock private UserRepository userRepository;
    @Mock private RefreshTokenRepository refreshTokenRepository;
    @Mock private TwoFactorSecretRepository twoFactorSecretRepository;
    @Mock private TwoFactorChallengeRepository twoFactorChallengeRepository;
    @Mock private BackupCodeRepository backupCodeRepository;
    @Mock private TwoFactorEncryptionService twoFactorEncryptionService;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private JwtTokenProvider jwtTokenProvider;

    private AuthService authService;

    private final UUID userId = UUID.randomUUID();
    private User activeUser;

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

        activeUser =
                User.builder()
                        .id(userId)
                        .email("alice+trading@crypto.local")
                        .username("alice_trader")
                        .passwordHash("$2a$12$dummyHash")
                        .enabled(true)
                        .build();
    }

    @Test
    @DisplayName("Successfully initiates 2FA setup for active user")
    void setup2fa_Success() {
        when(userRepository.findByIdForUpdate(userId)).thenReturn(Optional.of(activeUser));
        when(twoFactorSecretRepository.existsByUserIdAndEnabledTrue(userId)).thenReturn(false);
        when(twoFactorSecretRepository.findByUserId(userId)).thenReturn(Optional.empty());
        when(twoFactorEncryptionService.encrypt(anyString()))
                .thenReturn("mockEncryptedSecret64CharsBase64PayloadPadding12345678901234567890==");
        when(passwordEncoder.encode(anyString())).thenReturn("$2a$12$mockHashedBackupCodeValue");

        TwoFactorSetupResponse response = authService.setup2fa(userId);

        assertThat(response).isNotNull();
        assertThat(response.secret()).isNotNull().hasSize(32).matches("^[A-Z2-7]{32}$");
        assertThat(response.qrCodeUri())
                .startsWith("otpauth://totp/CryptoExchange:alice%2Btrading%40crypto.local?")
                .contains("secret=" + response.secret())
                .contains("issuer=CryptoExchange")
                .contains("algorithm=SHA1")
                .contains("digits=6")
                .contains("period=30");

        assertThat(response.backupCodes()).hasSize(10);
        for (String code : response.backupCodes()) {
            assertThat(code)
                    .matches(
                            "^[23456789ABCDEFGHJKLMNPQRSTUVWXYZ]{4}-[23456789ABCDEFGHJKLMNPQRSTUVWXYZ]{4}$");
        }

        ArgumentCaptor<TwoFactorSecret> secretCaptor =
                ArgumentCaptor.forClass(TwoFactorSecret.class);
        verify(twoFactorSecretRepository).save(secretCaptor.capture());
        TwoFactorSecret savedSecret = secretCaptor.getValue();
        assertThat(savedSecret.getUserId()).isEqualTo(userId);
        assertThat(savedSecret.getSecretEncrypted())
                .isEqualTo("mockEncryptedSecret64CharsBase64PayloadPadding12345678901234567890==");
        assertThat(savedSecret.isEnabled()).isFalse();

        verify(backupCodeRepository).deleteByUserIdAndUsedFalse(userId);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<BackupCode>> codesCaptor = ArgumentCaptor.forClass(List.class);
        verify(backupCodeRepository).saveAll(codesCaptor.capture());
        List<BackupCode> savedCodes = codesCaptor.getValue();
        assertThat(savedCodes).hasSize(10);
        for (BackupCode code : savedCodes) {
            assertThat(code.getUserId()).isEqualTo(userId);
            assertThat(code.getCodeHash()).isEqualTo("$2a$12$mockHashedBackupCodeValue");
            assertThat(code.isUsed()).isFalse();
        }
    }

    @Test
    @DisplayName("Re-setup while unverified updates existing secret and purges old backup codes")
    void setup2fa_ReSetup_UpdatesExistingUnverifiedSecret() {
        TwoFactorSecret existingSecret = TwoFactorSecret.create(userId, "oldEncryptedSecret");
        when(userRepository.findByIdForUpdate(userId)).thenReturn(Optional.of(activeUser));
        when(twoFactorSecretRepository.existsByUserIdAndEnabledTrue(userId)).thenReturn(false);
        when(twoFactorSecretRepository.findByUserId(userId))
                .thenReturn(Optional.of(existingSecret));
        when(twoFactorEncryptionService.encrypt(anyString())).thenReturn("newEncryptedSecret");
        when(passwordEncoder.encode(anyString())).thenReturn("$2a$12$newHash");

        TwoFactorSetupResponse response = authService.setup2fa(userId);

        assertThat(response).isNotNull();
        assertThat(existingSecret.getSecretEncrypted()).isEqualTo("newEncryptedSecret");
        assertThat(existingSecret.isEnabled()).isFalse();
        verify(twoFactorSecretRepository).save(existingSecret);
        verify(backupCodeRepository).deleteByUserIdAndUsedFalse(userId);
    }

    @Test
    @DisplayName("Setup fails with HTTP 409 Conflict when 2FA is already active")
    void setup2fa_AlreadyActive_ThrowsDuplicateResourceException() {
        when(userRepository.findByIdForUpdate(userId)).thenReturn(Optional.of(activeUser));
        when(twoFactorSecretRepository.existsByUserIdAndEnabledTrue(userId)).thenReturn(true);

        assertThatThrownBy(() -> authService.setup2fa(userId))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessageContaining(
                        "Two-factor authentication is already enabled for this account")
                .extracting("errorCode")
                .isEqualTo(ErrorCode.DUPLICATE_RESOURCE);

        verify(twoFactorEncryptionService, never()).encrypt(anyString());
        verify(backupCodeRepository, never()).deleteByUserIdAndUsedFalse(any());
        verify(backupCodeRepository, never()).saveAll(anyList());
    }

    @Test
    @DisplayName("Setup fails with HTTP 401 Unauthorized when userId is null")
    void setup2fa_NullUserId_ThrowsUnauthorizedException() {
        assertThatThrownBy(() -> authService.setup2fa(null))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("Authentication required");
    }

    @Test
    @DisplayName("Setup fails with HTTP 401 Unauthorized when user is not found or inactive")
    void setup2fa_UserNotFoundOrInactive_ThrowsUnauthorizedException() {
        when(userRepository.findByIdForUpdate(userId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authService.setup2fa(userId))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("User account not found or inactive");

        User inactiveUser =
                User.builder()
                        .id(userId)
                        .email("inactive@crypto.local")
                        .username("inactive_user")
                        .passwordHash("hash")
                        .enabled(false)
                        .build();
        when(userRepository.findByIdForUpdate(userId)).thenReturn(Optional.of(inactiveUser));

        assertThatThrownBy(() -> authService.setup2fa(userId))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("User account not found or inactive");

        User deletedUser =
                User.builder()
                        .id(userId)
                        .email("deleted@crypto.local")
                        .username("deleted_user")
                        .passwordHash("hash")
                        .deletedAt(Instant.now())
                        .enabled(true)
                        .build();
        when(userRepository.findByIdForUpdate(userId)).thenReturn(Optional.of(deletedUser));

        assertThatThrownBy(() -> authService.setup2fa(userId))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("User account not found or inactive");
    }
}
