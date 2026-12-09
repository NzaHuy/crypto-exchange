package com.cryptoexchange.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.auth.config.TwoFactorProperties;
import com.cryptoexchange.auth.domain.BackupCode;
import com.cryptoexchange.auth.domain.TwoFactorChallenge;
import com.cryptoexchange.auth.domain.TwoFactorSecret;
import com.cryptoexchange.auth.domain.User;
import com.cryptoexchange.auth.domain.UserRole;
import com.cryptoexchange.auth.dto.Login2faRequest;
import com.cryptoexchange.auth.dto.LoginRequest;
import com.cryptoexchange.auth.dto.LoginResponse;
import com.cryptoexchange.auth.dto.LoginResult;
import com.cryptoexchange.auth.dto.TwoFactorChallengeResponse;
import com.cryptoexchange.auth.repository.BackupCodeRepository;
import com.cryptoexchange.auth.repository.RefreshTokenRepository;
import com.cryptoexchange.auth.repository.TwoFactorChallengeRepository;
import com.cryptoexchange.auth.repository.TwoFactorSecretRepository;
import com.cryptoexchange.auth.repository.UserRepository;
import com.cryptoexchange.auth.security.InvalidTokenException;
import com.cryptoexchange.auth.security.JwtClaims;
import com.cryptoexchange.auth.security.JwtTokenProvider;
import com.cryptoexchange.auth.util.TotpVerifier;
import com.cryptoexchange.common.exception.UnauthorizedException;
import java.time.Instant;
import java.util.List;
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
@DisplayName("AuthService Challenged 2FA Login Unit Tests")
class AuthServiceLogin2faTest {

    private static final String BASE32_SECRET = "JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP";

    @Mock private UserRepository userRepository;
    @Mock private RefreshTokenRepository refreshTokenRepository;
    @Mock private TwoFactorSecretRepository twoFactorSecretRepository;
    @Mock private TwoFactorChallengeRepository twoFactorChallengeRepository;
    @Mock private BackupCodeRepository backupCodeRepository;
    @Mock private TwoFactorEncryptionService twoFactorEncryptionService;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private JwtTokenProvider jwtTokenProvider;

    private AuthService authService;
    private UUID userId;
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
        userId = UUID.randomUUID();
        activeUser =
                User.builder()
                        .id(userId)
                        .email("alice@crypto.local")
                        .username("alice_trader")
                        .passwordHash("hashed")
                        .role(UserRole.ROLE_USER)
                        .enabled(true)
                        .build();
    }

    @Test
    @DisplayName("login returns TwoFactorChallengeResponse and defers login audit when 2FA enabled")
    void login_when2faEnabled_returnsChallengeWithoutIssuingSessionTokens() {
        LoginRequest request = new LoginRequest("alice@crypto.local", "SecurePass123");
        when(userRepository.findByEmail("alice@crypto.local")).thenReturn(Optional.of(activeUser));
        when(passwordEncoder.matches("SecurePass123", "hashed")).thenReturn(true);
        when(twoFactorSecretRepository.existsByUserIdAndEnabledTrue(userId)).thenReturn(true);
        when(jwtTokenProvider.generateTemp2faToken(any(User.class), anyString()))
                .thenReturn("temp.2fa.jwt");

        LoginResult result = authService.login(request, "192.168.1.10", "Chrome");

        assertThat(result).isInstanceOf(TwoFactorChallengeResponse.class);
        TwoFactorChallengeResponse challengeResp = (TwoFactorChallengeResponse) result;
        assertThat(challengeResp.requires2FA()).isTrue();
        assertThat(challengeResp.tempToken()).isEqualTo("temp.2fa.jwt");

        verify(twoFactorChallengeRepository).save(any(TwoFactorChallenge.class));
        verify(userRepository, never()).save(any());
        verify(refreshTokenRepository, never()).save(any());
    }

    @Test
    @DisplayName("login2fa with valid TOTP marks challenge used, records step, and issues tokens")
    void login2fa_withValidTotp_succeedsAndRecordsStep() {
        String jti = UUID.randomUUID().toString();
        TwoFactorChallenge challenge =
                TwoFactorChallenge.create(userId, jti, Instant.now().plusSeconds(300));
        TwoFactorSecret secret = TwoFactorSecret.create(userId, "enc-secret");
        secret.enable();

        Instant now = Instant.now();
        String validTotp = TotpVerifier.generateCode(BASE32_SECRET, now);
        Login2faRequest request = new Login2faRequest("temp.2fa.jwt", validTotp, null);

        when(jwtTokenProvider.parseAndValidateTemp2faToken("temp.2fa.jwt"))
                .thenReturn(new JwtClaims(userId, UserRole.ROLE_USER, jti, now.plusSeconds(300)));
        when(twoFactorChallengeRepository.findByJtiForUpdate(jti))
                .thenReturn(Optional.of(challenge));
        when(userRepository.findById(userId)).thenReturn(Optional.of(activeUser));
        when(twoFactorSecretRepository.findByUserIdForUpdate(userId))
                .thenReturn(Optional.of(secret));
        when(twoFactorEncryptionService.decrypt("enc-secret")).thenReturn(BASE32_SECRET);
        when(jwtTokenProvider.generateAccessToken(activeUser)).thenReturn("access.jwt");
        when(jwtTokenProvider.generateRefreshToken()).thenReturn("refresh.opaque");
        when(jwtTokenProvider.hashToken("refresh.opaque")).thenReturn("refresh-hash");
        when(jwtTokenProvider.getRefreshTokenExpirationSeconds()).thenReturn(604800L);
        when(jwtTokenProvider.getAccessTokenExpirationSeconds()).thenReturn(900L);

        LoginResponse response = authService.login2fa(request, "192.168.1.10", "Chrome");

        assertThat(response.accessToken()).isEqualTo("access.jwt");
        assertThat(challenge.isUsed()).isTrue();
        assertThat(secret.getLastUsedStep()).isNotNull();
        assertThat(activeUser.getLastLoginIp()).isEqualTo("192.168.1.10");
        verify(refreshTokenRepository).save(any());
    }

    @Test
    @DisplayName("login2fa rejects TOTP replay within same or earlier time step")
    void login2fa_withReplayedTotpStep_throws401AndIncrementsAttempts() {
        String jti = UUID.randomUUID().toString();
        Instant now = Instant.now();
        TwoFactorChallenge challenge = TwoFactorChallenge.create(userId, jti, now.plusSeconds(300));
        TwoFactorSecret secret = TwoFactorSecret.create(userId, "enc-secret");
        secret.enable();
        long currentStep = Math.floorDiv(now.getEpochSecond(), TotpVerifier.PERIOD_SECONDS);
        secret.recordUsedStep(currentStep + 1);

        String validTotp = TotpVerifier.generateCode(BASE32_SECRET, now);
        Login2faRequest request = new Login2faRequest("temp.2fa.jwt", validTotp, null);

        when(jwtTokenProvider.parseAndValidateTemp2faToken("temp.2fa.jwt"))
                .thenReturn(new JwtClaims(userId, UserRole.ROLE_USER, jti, now.plusSeconds(300)));
        when(twoFactorChallengeRepository.findByJtiForUpdate(jti))
                .thenReturn(Optional.of(challenge));
        when(userRepository.findById(userId)).thenReturn(Optional.of(activeUser));
        when(twoFactorSecretRepository.findByUserIdForUpdate(userId))
                .thenReturn(Optional.of(secret));
        when(twoFactorEncryptionService.decrypt("enc-secret")).thenReturn(BASE32_SECRET);

        assertThatThrownBy(() -> authService.login2fa(request, "192.168.1.10", "Chrome"))
                .isInstanceOf(UnauthorizedException.class);
        assertThat(challenge.getAttempts()).isEqualTo(1);
        assertThat(challenge.isUsed()).isFalse();
    }

    @Test
    @DisplayName("login2fa with valid backup code marks backup code used and issues tokens")
    void login2fa_withValidBackupCode_succeedsAndMarksCodeUsed() {
        String jti = UUID.randomUUID().toString();
        Instant now = Instant.now();
        TwoFactorChallenge challenge = TwoFactorChallenge.create(userId, jti, now.plusSeconds(300));
        TwoFactorSecret secret = TwoFactorSecret.create(userId, "enc-secret");
        secret.enable();
        BackupCode backupCode = BackupCode.create(userId, "bcrypt-hash");

        Login2faRequest request = new Login2faRequest("temp.2fa.jwt", null, "3k7p9w2m");

        when(jwtTokenProvider.parseAndValidateTemp2faToken("temp.2fa.jwt"))
                .thenReturn(new JwtClaims(userId, UserRole.ROLE_USER, jti, now.plusSeconds(300)));
        when(twoFactorChallengeRepository.findByJtiForUpdate(jti))
                .thenReturn(Optional.of(challenge));
        when(userRepository.findById(userId)).thenReturn(Optional.of(activeUser));
        when(twoFactorSecretRepository.findByUserIdForUpdate(userId))
                .thenReturn(Optional.of(secret));
        when(backupCodeRepository.findByUserIdAndUsedFalse(userId)).thenReturn(List.of(backupCode));
        when(passwordEncoder.matches("3K7P-9W2M", "bcrypt-hash")).thenReturn(true);
        when(jwtTokenProvider.generateAccessToken(activeUser)).thenReturn("access.jwt");
        when(jwtTokenProvider.generateRefreshToken()).thenReturn("refresh.opaque");
        when(jwtTokenProvider.hashToken("refresh.opaque")).thenReturn("refresh-hash");
        when(jwtTokenProvider.getRefreshTokenExpirationSeconds()).thenReturn(604800L);
        when(jwtTokenProvider.getAccessTokenExpirationSeconds()).thenReturn(900L);

        LoginResponse response = authService.login2fa(request, "192.168.1.10", "Chrome");

        assertThat(response.accessToken()).isEqualTo("access.jwt");
        assertThat(backupCode.isUsed()).isTrue();
        assertThat(challenge.isUsed()).isTrue();
    }

    @Test
    @DisplayName("login2fa rejects invalid tempToken with UnauthorizedException")
    void login2fa_withInvalidTempToken_throws401() {
        Login2faRequest request = new Login2faRequest("bad.jwt", "123456", null);
        when(jwtTokenProvider.parseAndValidateTemp2faToken("bad.jwt"))
                .thenThrow(new InvalidTokenException("bad"));

        assertThatThrownBy(() -> authService.login2fa(request, "192.168.1.10", "Chrome"))
                .isInstanceOf(UnauthorizedException.class);
    }
}
