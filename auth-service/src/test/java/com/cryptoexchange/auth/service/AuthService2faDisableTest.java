package com.cryptoexchange.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.cryptoexchange.auth.config.TwoFactorProperties;
import com.cryptoexchange.auth.domain.TwoFactorSecret;
import com.cryptoexchange.auth.domain.User;
import com.cryptoexchange.auth.dto.TwoFactorDisableRequest;
import com.cryptoexchange.auth.dto.TwoFactorDisableResponse;
import com.cryptoexchange.auth.repository.BackupCodeRepository;
import com.cryptoexchange.auth.repository.RefreshTokenRepository;
import com.cryptoexchange.auth.repository.TwoFactorChallengeRepository;
import com.cryptoexchange.auth.repository.TwoFactorSecretRepository;
import com.cryptoexchange.auth.repository.UserRepository;
import com.cryptoexchange.auth.security.JwtTokenProvider;
import com.cryptoexchange.auth.util.TotpVerifier;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.BusinessException;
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
@DisplayName("AuthService.disable2fa Unit Tests")
class AuthService2faDisableTest {

    private static final String BASE32_SECRET = "JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP";
    private static final String ENCRYPTED_SECRET = "encrypted-base64-payload";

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
                        .email("alice@crypto.local")
                        .username("alice_trader")
                        .passwordHash("$2a$12$dummyHash")
                        .enabled(true)
                        .build();
    }

    @Test
    @DisplayName(
            "Valid TOTP code hard-deletes secret, backup codes, and pending challenges while preserving refresh tokens")
    void disable2fa_ValidCode_Purges2faDataAndPreservesSessions() {
        TwoFactorSecret enabledSecret =
                TwoFactorSecret.builder()
                        .id(UUID.randomUUID())
                        .userId(userId)
                        .secretEncrypted(ENCRYPTED_SECRET)
                        .enabled(true)
                        .verifiedAt(Instant.now().minusSeconds(60))
                        .build();
        String validCode = TotpVerifier.generateCode(BASE32_SECRET, Instant.now());

        when(userRepository.findByIdForUpdate(userId)).thenReturn(Optional.of(activeUser));
        when(twoFactorSecretRepository.findByUserIdForUpdate(userId))
                .thenReturn(Optional.of(enabledSecret));
        when(twoFactorEncryptionService.decrypt(ENCRYPTED_SECRET)).thenReturn(BASE32_SECRET);

        TwoFactorDisableResponse response =
                authService.disable2fa(userId, new TwoFactorDisableRequest(validCode));

        assertThat(response.enabled()).isFalse();
        verify(twoFactorSecretRepository).delete(enabledSecret);
        verify(backupCodeRepository).deleteAllByUserId(userId);
        verify(twoFactorChallengeRepository).deleteByUserIdAndUsedFalse(userId);
        verifyNoInteractions(refreshTokenRepository);
    }

    @Test
    @DisplayName("Invalid TOTP code throws BusinessException INVALID_2FA_CODE and deletes nothing")
    void disable2fa_InvalidCode_ThrowsBusinessException() {
        TwoFactorSecret enabledSecret =
                TwoFactorSecret.builder()
                        .id(UUID.randomUUID())
                        .userId(userId)
                        .secretEncrypted(ENCRYPTED_SECRET)
                        .enabled(true)
                        .verifiedAt(Instant.now().minusSeconds(60))
                        .build();
        String validCode = TotpVerifier.generateCode(BASE32_SECRET, Instant.now());
        String wrongCode = validCode.equals("000000") ? "999999" : "000000";

        when(userRepository.findByIdForUpdate(userId)).thenReturn(Optional.of(activeUser));
        when(twoFactorSecretRepository.findByUserIdForUpdate(userId))
                .thenReturn(Optional.of(enabledSecret));
        when(twoFactorEncryptionService.decrypt(ENCRYPTED_SECRET)).thenReturn(BASE32_SECRET);

        assertThatThrownBy(
                        () ->
                                authService.disable2fa(
                                        userId, new TwoFactorDisableRequest(wrongCode)))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex -> {
                            BusinessException be = (BusinessException) ex;
                            assertThat(be.getErrorCode()).isEqualTo(ErrorCode.INVALID_2FA_CODE);
                        });

        verify(twoFactorSecretRepository, never()).delete(any());
        verify(backupCodeRepository, never()).deleteAllByUserId(any());
        verify(twoFactorChallengeRepository, never()).deleteByUserIdAndUsedFalse(any());
    }

    @Test
    @DisplayName("Replayed TOTP step throws BusinessException INVALID_2FA_CODE and deletes nothing")
    void disable2fa_ReplayedTotpStep_ThrowsBusinessException() {
        Instant now = Instant.now();
        String replayedCode = TotpVerifier.generateCode(BASE32_SECRET, now);
        long currentStep =
                TotpVerifier.verifyAndGetStep(BASE32_SECRET, replayedCode, now).orElseThrow();
        TwoFactorSecret enabledSecret =
                TwoFactorSecret.builder()
                        .id(UUID.randomUUID())
                        .userId(userId)
                        .secretEncrypted(ENCRYPTED_SECRET)
                        .enabled(true)
                        .verifiedAt(now.minusSeconds(60))
                        .build();
        enabledSecret.recordUsedStep(currentStep);

        when(userRepository.findByIdForUpdate(userId)).thenReturn(Optional.of(activeUser));
        when(twoFactorSecretRepository.findByUserIdForUpdate(userId))
                .thenReturn(Optional.of(enabledSecret));
        when(twoFactorEncryptionService.decrypt(ENCRYPTED_SECRET)).thenReturn(BASE32_SECRET);

        assertThatThrownBy(
                        () ->
                                authService.disable2fa(
                                        userId, new TwoFactorDisableRequest(replayedCode)))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex -> {
                            BusinessException be = (BusinessException) ex;
                            assertThat(be.getErrorCode()).isEqualTo(ErrorCode.INVALID_2FA_CODE);
                        });

        verify(twoFactorSecretRepository, never()).delete(any());
        verify(backupCodeRepository, never()).deleteAllByUserId(any());
        verify(twoFactorChallengeRepository, never()).deleteByUserIdAndUsedFalse(any());
    }

    @Test
    @DisplayName("Missing TwoFactorSecret throws BusinessException TWO_FACTOR_NOT_ENABLED")
    void disable2fa_NoSecret_ThrowsTwoFactorNotEnabled() {
        when(userRepository.findByIdForUpdate(userId)).thenReturn(Optional.of(activeUser));
        when(twoFactorSecretRepository.findByUserIdForUpdate(userId)).thenReturn(Optional.empty());

        assertThatThrownBy(
                        () -> authService.disable2fa(userId, new TwoFactorDisableRequest("123456")))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex -> {
                            BusinessException be = (BusinessException) ex;
                            assertThat(be.getErrorCode())
                                    .isEqualTo(ErrorCode.TWO_FACTOR_NOT_ENABLED);
                        });

        verify(twoFactorEncryptionService, never()).decrypt(any());
    }

    @Test
    @DisplayName(
            "Pending (unverified) TwoFactorSecret throws BusinessException TWO_FACTOR_NOT_ENABLED")
    void disable2fa_PendingSecret_ThrowsTwoFactorNotEnabled() {
        TwoFactorSecret pendingSecret = TwoFactorSecret.create(userId, ENCRYPTED_SECRET);

        when(userRepository.findByIdForUpdate(userId)).thenReturn(Optional.of(activeUser));
        when(twoFactorSecretRepository.findByUserIdForUpdate(userId))
                .thenReturn(Optional.of(pendingSecret));

        assertThatThrownBy(
                        () -> authService.disable2fa(userId, new TwoFactorDisableRequest("123456")))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex -> {
                            BusinessException be = (BusinessException) ex;
                            assertThat(be.getErrorCode())
                                    .isEqualTo(ErrorCode.TWO_FACTOR_NOT_ENABLED);
                        });

        verify(twoFactorEncryptionService, never()).decrypt(any());
    }

    @Test
    @DisplayName("Null userId throws UnauthorizedException")
    void disable2fa_NullUserId_ThrowsUnauthorizedException() {
        assertThatThrownBy(
                        () -> authService.disable2fa(null, new TwoFactorDisableRequest("123456")))
                .isInstanceOf(UnauthorizedException.class);
    }
}
