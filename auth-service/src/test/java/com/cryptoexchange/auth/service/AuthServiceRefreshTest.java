package com.cryptoexchange.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.auth.config.TwoFactorProperties;
import com.cryptoexchange.auth.domain.RefreshToken;
import com.cryptoexchange.auth.domain.User;
import com.cryptoexchange.auth.dto.LoginResponse;
import com.cryptoexchange.auth.dto.RefreshTokenRequest;
import com.cryptoexchange.auth.repository.BackupCodeRepository;
import com.cryptoexchange.auth.repository.RefreshTokenRepository;
import com.cryptoexchange.auth.repository.TwoFactorChallengeRepository;
import com.cryptoexchange.auth.repository.TwoFactorSecretRepository;
import com.cryptoexchange.auth.repository.UserRepository;
import com.cryptoexchange.auth.security.JwtTokenProvider;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.UnauthorizedException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
class AuthServiceRefreshTest {

    @Mock private UserRepository userRepository;
    @Mock private RefreshTokenRepository refreshTokenRepository;
    @Mock private TwoFactorSecretRepository twoFactorSecretRepository;
    @Mock private TwoFactorChallengeRepository twoFactorChallengeRepository;
    @Mock private BackupCodeRepository backupCodeRepository;
    @Mock private TwoFactorEncryptionService twoFactorEncryptionService;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private JwtTokenProvider jwtTokenProvider;

    private AuthService authService;

    private User testUser;
    private String rawOldToken;
    private String oldTokenHash;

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

        testUser = User.register("trader@crypto.local", "trader_joe", "$2a$12$dummyHash");
        // set ID via reflection or domain
        testUser.ensureId();

        rawOldToken = "mock-old-refresh-token";
        oldTokenHash = "mock-old-token-hash";
    }

    @Test
    @DisplayName("Should successfully rotate active refresh token and issue new token pair")
    void refreshToken_withValidActiveToken_rotatesTokenSuccessfully() {
        RefreshTokenRequest request = new RefreshTokenRequest(rawOldToken);
        String clientIp = "192.168.1.100";
        String userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64)";

        Instant futureExpiry = Instant.now().plus(7, ChronoUnit.DAYS);
        RefreshToken oldToken =
                RefreshToken.create(testUser.getId(), oldTokenHash, "OldDevice", futureExpiry);

        String newRawToken = "mock-new-refresh-token";
        String newTokenHash = "mock-new-token-hash";
        String newAccessToken = "header.payload.signature-rs256";

        when(jwtTokenProvider.hashToken(rawOldToken)).thenReturn(oldTokenHash);
        when(refreshTokenRepository.findByTokenHashForUpdate(oldTokenHash))
                .thenReturn(Optional.of(oldToken));
        when(userRepository.findById(testUser.getId())).thenReturn(Optional.of(testUser));
        when(jwtTokenProvider.generateAccessToken(testUser)).thenReturn(newAccessToken);
        when(jwtTokenProvider.generateRefreshToken()).thenReturn(newRawToken);
        when(jwtTokenProvider.hashToken(newRawToken)).thenReturn(newTokenHash);
        when(jwtTokenProvider.getRefreshTokenExpirationSeconds()).thenReturn(604800L);
        when(jwtTokenProvider.getAccessTokenExpirationSeconds()).thenReturn(900L);

        LoginResponse response = authService.refreshToken(request, clientIp, userAgent);

        assertThat(response).isNotNull();
        assertThat(response.accessToken()).isEqualTo(newAccessToken);
        assertThat(response.refreshToken()).isEqualTo(newRawToken);
        assertThat(response.expiresIn()).isEqualTo(900L);

        // Verify old token was revoked
        assertThat(oldToken.isRevoked()).isTrue();

        // Verify new token persisted
        ArgumentCaptor<RefreshToken> captor = ArgumentCaptor.forClass(RefreshToken.class);
        verify(refreshTokenRepository).save(captor.capture());
        RefreshToken savedToken = captor.getValue();
        assertThat(savedToken.getUserId()).isEqualTo(testUser.getId());
        assertThat(savedToken.getTokenHash()).isEqualTo(newTokenHash);
        assertThat(savedToken.getDeviceInfo()).isEqualTo(userAgent);
        assertThat(savedToken.isRevoked()).isFalse();

        // Verify reuse defense was NOT triggered
        verify(refreshTokenRepository, never()).revokeAllByUserId(any());
    }

    @Test
    @DisplayName("Should throw 401 UNAUTHORIZED when refresh token does not exist in database")
    void refreshToken_withNonExistentToken_throwsUnauthorized() {
        RefreshTokenRequest request = new RefreshTokenRequest(rawOldToken);
        when(jwtTokenProvider.hashToken(rawOldToken)).thenReturn(oldTokenHash);
        when(refreshTokenRepository.findByTokenHashForUpdate(oldTokenHash))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> authService.refreshToken(request, "127.0.0.1", "curl/8.0"))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("Invalid or expired refresh token")
                .extracting("errorCode")
                .isEqualTo(ErrorCode.UNAUTHORIZED);

        verify(refreshTokenRepository, never()).revokeAllByUserId(any());
        verify(jwtTokenProvider, never()).generateAccessToken(any());
        verify(refreshTokenRepository, never()).save(any());
    }

    @Test
    @DisplayName("Should throw 401 UNAUTHORIZED when refresh token is expired")
    void refreshToken_withExpiredToken_throwsUnauthorized() {
        RefreshTokenRequest request = new RefreshTokenRequest(rawOldToken);
        Instant pastExpiry = Instant.now().minus(1, ChronoUnit.MINUTES);
        RefreshToken expiredToken =
                RefreshToken.create(testUser.getId(), oldTokenHash, "Device", pastExpiry);

        when(jwtTokenProvider.hashToken(rawOldToken)).thenReturn(oldTokenHash);
        when(refreshTokenRepository.findByTokenHashForUpdate(oldTokenHash))
                .thenReturn(Optional.of(expiredToken));

        assertThatThrownBy(() -> authService.refreshToken(request, "127.0.0.1", "curl/8.0"))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("Invalid or expired refresh token")
                .extracting("errorCode")
                .isEqualTo(ErrorCode.UNAUTHORIZED);

        verify(refreshTokenRepository, never()).revokeAllByUserId(any());
        verify(jwtTokenProvider, never()).generateAccessToken(any());
        verify(refreshTokenRepository, never()).save(any());
    }

    @Test
    @DisplayName(
            "Should detect reuse when token is already revoked, revoke all sessions, and throw 401")
    void refreshToken_withRevokedToken_triggersCompromiseDefenseAndRevokesAllSessions() {
        RefreshTokenRequest request = new RefreshTokenRequest(rawOldToken);
        Instant futureExpiry = Instant.now().plus(7, ChronoUnit.DAYS);
        RefreshToken revokedToken =
                RefreshToken.create(testUser.getId(), oldTokenHash, "Device", futureExpiry);
        revokedToken.revoke();

        when(jwtTokenProvider.hashToken(rawOldToken)).thenReturn(oldTokenHash);
        when(refreshTokenRepository.findByTokenHashForUpdate(oldTokenHash))
                .thenReturn(Optional.of(revokedToken));

        assertThatThrownBy(
                        () ->
                                authService.refreshToken(
                                        request, "203.0.113.42", "MaliciousClient/1.0"))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("Invalid or expired refresh token")
                .extracting("errorCode")
                .isEqualTo(ErrorCode.UNAUTHORIZED);

        // Critical compromise defense assertions
        verify(refreshTokenRepository).revokeAllByUserId(testUser.getId());
        verify(jwtTokenProvider, never()).generateAccessToken(any());
        verify(refreshTokenRepository, never()).save(any());
    }

    @Test
    @DisplayName("Should throw 401 UNAUTHORIZED when user account is disabled or deleted")
    void refreshToken_withInactiveUser_throwsUnauthorized() {
        RefreshTokenRequest request = new RefreshTokenRequest(rawOldToken);
        Instant futureExpiry = Instant.now().plus(7, ChronoUnit.DAYS);
        RefreshToken activeToken =
                RefreshToken.create(testUser.getId(), oldTokenHash, "Device", futureExpiry);

        // disable user
        testUser.deactivate();

        when(jwtTokenProvider.hashToken(rawOldToken)).thenReturn(oldTokenHash);
        when(refreshTokenRepository.findByTokenHashForUpdate(oldTokenHash))
                .thenReturn(Optional.of(activeToken));
        when(userRepository.findById(testUser.getId())).thenReturn(Optional.of(testUser));

        assertThatThrownBy(() -> authService.refreshToken(request, "127.0.0.1", "test"))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("User account is inactive or disabled")
                .extracting("errorCode")
                .isEqualTo(ErrorCode.UNAUTHORIZED);

        verify(jwtTokenProvider, never()).generateAccessToken(any());
        verify(refreshTokenRepository, never()).save(any());
    }

    @Test
    @DisplayName("Should truncate user-agent to 255 characters when generating new token")
    void refreshToken_withOversizedUserAgent_truncatesDeviceInfo() {
        RefreshTokenRequest request = new RefreshTokenRequest(rawOldToken);
        String oversizedUserAgent = "A".repeat(500);

        Instant futureExpiry = Instant.now().plus(7, ChronoUnit.DAYS);
        RefreshToken oldToken =
                RefreshToken.create(testUser.getId(), oldTokenHash, "Device", futureExpiry);

        when(jwtTokenProvider.hashToken(rawOldToken)).thenReturn(oldTokenHash);
        when(refreshTokenRepository.findByTokenHashForUpdate(oldTokenHash))
                .thenReturn(Optional.of(oldToken));
        when(userRepository.findById(testUser.getId())).thenReturn(Optional.of(testUser));
        when(jwtTokenProvider.generateAccessToken(testUser)).thenReturn("accessToken");
        when(jwtTokenProvider.generateRefreshToken()).thenReturn("newRawToken");
        when(jwtTokenProvider.hashToken("newRawToken")).thenReturn("newHash");
        when(jwtTokenProvider.getRefreshTokenExpirationSeconds()).thenReturn(604800L);
        when(jwtTokenProvider.getAccessTokenExpirationSeconds()).thenReturn(900L);

        authService.refreshToken(request, "127.0.0.1", oversizedUserAgent);

        ArgumentCaptor<RefreshToken> captor = ArgumentCaptor.forClass(RefreshToken.class);
        verify(refreshTokenRepository).save(captor.capture());
        assertThat(captor.getValue().getDeviceInfo()).hasSize(255);
        assertThat(captor.getValue().getDeviceInfo()).isEqualTo("A".repeat(255));
    }
}
