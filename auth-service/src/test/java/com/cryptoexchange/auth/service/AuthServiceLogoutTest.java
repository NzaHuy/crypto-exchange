package com.cryptoexchange.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.auth.config.TwoFactorProperties;
import com.cryptoexchange.auth.domain.RefreshToken;
import com.cryptoexchange.auth.dto.LogoutRequest;
import com.cryptoexchange.auth.repository.BackupCodeRepository;
import com.cryptoexchange.auth.repository.RefreshTokenRepository;
import com.cryptoexchange.auth.repository.TwoFactorChallengeRepository;
import com.cryptoexchange.auth.repository.TwoFactorSecretRepository;
import com.cryptoexchange.auth.repository.UserRepository;
import com.cryptoexchange.auth.security.JwtTokenProvider;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
class AuthServiceLogoutTest {

    @Mock private UserRepository userRepository;
    @Mock private RefreshTokenRepository refreshTokenRepository;
    @Mock private TwoFactorSecretRepository twoFactorSecretRepository;
    @Mock private TwoFactorChallengeRepository twoFactorChallengeRepository;
    @Mock private BackupCodeRepository backupCodeRepository;
    @Mock private TwoFactorEncryptionService twoFactorEncryptionService;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private JwtTokenProvider jwtTokenProvider;

    private AuthService authService;

    private static final String RAW_TOKEN = "sample-raw-refresh-token-xyz";
    private static final String TOKEN_HASH = "hashed-refresh-token-sha256";
    private final UUID userId = UUID.randomUUID();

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
    @DisplayName("Active refresh token is marked revoked and saved to repository")
    void logout_withActiveToken_revokesAndSavesToken() {
        LogoutRequest request = new LogoutRequest(RAW_TOKEN);
        when(jwtTokenProvider.hashToken(RAW_TOKEN)).thenReturn(TOKEN_HASH);

        RefreshToken activeToken =
                RefreshToken.create(
                        userId, TOKEN_HASH, "Chrome/Linux", Instant.now().plus(7, ChronoUnit.DAYS));
        when(refreshTokenRepository.findByTokenHashForUpdate(TOKEN_HASH))
                .thenReturn(Optional.of(activeToken));

        authService.logout(request);

        ArgumentCaptor<RefreshToken> tokenCaptor = ArgumentCaptor.forClass(RefreshToken.class);
        verify(refreshTokenRepository).save(tokenCaptor.capture());
        RefreshToken saved = tokenCaptor.getValue();
        assertThat(saved.isRevoked()).isTrue();
        verify(refreshTokenRepository, never()).revokeAllByUserId(any());
    }

    @Test
    @DisplayName(
            "Already revoked refresh token completes idempotently without error and does not trigger reuse detection")
    void logout_withAlreadyRevokedToken_completesIdempotentlyWithoutError() {
        LogoutRequest request = new LogoutRequest(RAW_TOKEN);
        when(jwtTokenProvider.hashToken(RAW_TOKEN)).thenReturn(TOKEN_HASH);

        RefreshToken revokedToken =
                RefreshToken.create(
                        userId, TOKEN_HASH, "Chrome/Linux", Instant.now().plus(7, ChronoUnit.DAYS));
        revokedToken.revoke();
        assertThat(revokedToken.isRevoked()).isTrue();

        when(refreshTokenRepository.findByTokenHashForUpdate(TOKEN_HASH))
                .thenReturn(Optional.of(revokedToken));

        authService.logout(request);

        verify(refreshTokenRepository, never()).save(any());
        verify(refreshTokenRepository, never()).revokeAllByUserId(any());
    }

    @Test
    @DisplayName("Non-existent refresh token completes idempotently without error")
    void logout_withNonExistentToken_completesIdempotentlyWithoutError() {
        LogoutRequest request = new LogoutRequest(RAW_TOKEN);
        when(jwtTokenProvider.hashToken(RAW_TOKEN)).thenReturn(TOKEN_HASH);
        when(refreshTokenRepository.findByTokenHashForUpdate(TOKEN_HASH))
                .thenReturn(Optional.empty());

        authService.logout(request);

        verify(refreshTokenRepository, never()).save(any());
        verify(refreshTokenRepository, never()).revokeAllByUserId(any());
    }
}
