package com.cryptoexchange.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.auth.config.TwoFactorProperties;
import com.cryptoexchange.auth.domain.TwoFactorSecret;
import com.cryptoexchange.auth.domain.User;
import com.cryptoexchange.auth.dto.TwoFactorVerifyRequest;
import com.cryptoexchange.auth.dto.TwoFactorVerifyResponse;
import com.cryptoexchange.auth.repository.BackupCodeRepository;
import com.cryptoexchange.auth.repository.RefreshTokenRepository;
import com.cryptoexchange.auth.repository.TwoFactorChallengeRepository;
import com.cryptoexchange.auth.repository.TwoFactorSecretRepository;
import com.cryptoexchange.auth.repository.UserRepository;
import com.cryptoexchange.auth.security.JwtTokenProvider;
import com.cryptoexchange.auth.util.TotpVerifier;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.BusinessException;
import com.cryptoexchange.common.exception.DuplicateResourceException;
import com.cryptoexchange.common.exception.ResourceNotFoundException;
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
@DisplayName("AuthService.verify2fa Unit Tests")
class AuthService2faVerifyTest {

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
    @DisplayName("Valid TOTP code enables 2FA, records verifiedAt, and persists secret")
    void verify2fa_ValidCode_Enables2fa() {
        TwoFactorSecret pendingSecret = TwoFactorSecret.create(userId, ENCRYPTED_SECRET);
        String validCode = TotpVerifier.generateCode(BASE32_SECRET, Instant.now());

        when(userRepository.findByIdForUpdate(userId)).thenReturn(Optional.of(activeUser));
        when(twoFactorSecretRepository.findByUserId(userId)).thenReturn(Optional.of(pendingSecret));
        when(twoFactorEncryptionService.decrypt(ENCRYPTED_SECRET)).thenReturn(BASE32_SECRET);

        TwoFactorVerifyResponse response =
                authService.verify2fa(userId, new TwoFactorVerifyRequest(validCode));

        assertThat(response.enabled()).isTrue();
        assertThat(response.verifiedAt()).isNotNull();
        assertThat(pendingSecret.isEnabled()).isTrue();
        assertThat(pendingSecret.getVerifiedAt()).isEqualTo(response.verifiedAt());
        verify(twoFactorSecretRepository).save(pendingSecret);
    }

    @Test
    @DisplayName("Invalid TOTP code throws BusinessException with INVALID_2FA_CODE")
    void verify2fa_InvalidCode_ThrowsBusinessException() {
        TwoFactorSecret pendingSecret = TwoFactorSecret.create(userId, ENCRYPTED_SECRET);
        String validCode = TotpVerifier.generateCode(BASE32_SECRET, Instant.now());
        String wrongCode = validCode.equals("000000") ? "999999" : "000000";

        when(userRepository.findByIdForUpdate(userId)).thenReturn(Optional.of(activeUser));
        when(twoFactorSecretRepository.findByUserId(userId)).thenReturn(Optional.of(pendingSecret));
        when(twoFactorEncryptionService.decrypt(ENCRYPTED_SECRET)).thenReturn(BASE32_SECRET);

        assertThatThrownBy(
                        () -> authService.verify2fa(userId, new TwoFactorVerifyRequest(wrongCode)))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex -> {
                            BusinessException be = (BusinessException) ex;
                            assertThat(be.getErrorCode()).isEqualTo(ErrorCode.INVALID_2FA_CODE);
                        });

        assertThat(pendingSecret.isEnabled()).isFalse();
        verify(twoFactorSecretRepository, never()).save(any());
    }

    @Test
    @DisplayName("Expired TOTP code outside drift window throws BusinessException")
    void verify2fa_ExpiredCode_ThrowsBusinessException() {
        TwoFactorSecret pendingSecret = TwoFactorSecret.create(userId, ENCRYPTED_SECRET);
        String expiredCode =
                TotpVerifier.generateCode(BASE32_SECRET, Instant.now().minusSeconds(300));

        when(userRepository.findByIdForUpdate(userId)).thenReturn(Optional.of(activeUser));
        when(twoFactorSecretRepository.findByUserId(userId)).thenReturn(Optional.of(pendingSecret));
        when(twoFactorEncryptionService.decrypt(ENCRYPTED_SECRET)).thenReturn(BASE32_SECRET);

        assertThatThrownBy(
                        () ->
                                authService.verify2fa(
                                        userId, new TwoFactorVerifyRequest(expiredCode)))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex -> {
                            BusinessException be = (BusinessException) ex;
                            assertThat(be.getErrorCode()).isEqualTo(ErrorCode.INVALID_2FA_CODE);
                        });

        assertThat(pendingSecret.isEnabled()).isFalse();
        verify(twoFactorSecretRepository, never()).save(any());
    }

    @Test
    @DisplayName("Already enabled 2FA throws DuplicateResourceException (409 Conflict)")
    void verify2fa_AlreadyEnabled_ThrowsDuplicateResourceException() {
        TwoFactorSecret enabledSecret =
                TwoFactorSecret.builder()
                        .id(UUID.randomUUID())
                        .userId(userId)
                        .secretEncrypted(ENCRYPTED_SECRET)
                        .enabled(true)
                        .verifiedAt(Instant.now().minusSeconds(60))
                        .build();

        when(userRepository.findByIdForUpdate(userId)).thenReturn(Optional.of(activeUser));
        when(twoFactorSecretRepository.findByUserId(userId)).thenReturn(Optional.of(enabledSecret));

        assertThatThrownBy(
                        () -> authService.verify2fa(userId, new TwoFactorVerifyRequest("123456")))
                .isInstanceOf(DuplicateResourceException.class)
                .satisfies(
                        ex -> {
                            DuplicateResourceException de = (DuplicateResourceException) ex;
                            assertThat(de.getErrorCode()).isEqualTo(ErrorCode.DUPLICATE_RESOURCE);
                        });

        verify(twoFactorEncryptionService, never()).decrypt(any());
        verify(twoFactorSecretRepository, never()).save(any());
    }

    @Test
    @DisplayName("Missing TwoFactorSecret throws ResourceNotFoundException (404 Not Found)")
    void verify2fa_SecretNotFound_ThrowsResourceNotFoundException() {
        when(userRepository.findByIdForUpdate(userId)).thenReturn(Optional.of(activeUser));
        when(twoFactorSecretRepository.findByUserId(userId)).thenReturn(Optional.empty());

        assertThatThrownBy(
                        () -> authService.verify2fa(userId, new TwoFactorVerifyRequest("123456")))
                .isInstanceOf(ResourceNotFoundException.class)
                .satisfies(
                        ex -> {
                            ResourceNotFoundException re = (ResourceNotFoundException) ex;
                            assertThat(re.getErrorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
                        });

        verify(twoFactorEncryptionService, never()).decrypt(any());
    }

    @Test
    @DisplayName("Null userId throws UnauthorizedException")
    void verify2fa_NullUserId_ThrowsUnauthorizedException() {
        assertThatThrownBy(() -> authService.verify2fa(null, new TwoFactorVerifyRequest("123456")))
                .isInstanceOf(UnauthorizedException.class);
    }
}
