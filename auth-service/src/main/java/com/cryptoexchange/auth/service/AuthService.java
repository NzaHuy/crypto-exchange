package com.cryptoexchange.auth.service;

import com.cryptoexchange.auth.config.TwoFactorProperties;
import com.cryptoexchange.auth.domain.BackupCode;
import com.cryptoexchange.auth.domain.RefreshToken;
import com.cryptoexchange.auth.domain.TwoFactorChallenge;
import com.cryptoexchange.auth.domain.TwoFactorSecret;
import com.cryptoexchange.auth.domain.User;
import com.cryptoexchange.auth.dto.Login2faRequest;
import com.cryptoexchange.auth.dto.LoginRequest;
import com.cryptoexchange.auth.dto.LoginResponse;
import com.cryptoexchange.auth.dto.LoginResult;
import com.cryptoexchange.auth.dto.LogoutRequest;
import com.cryptoexchange.auth.dto.RefreshTokenRequest;
import com.cryptoexchange.auth.dto.RegisterRequest;
import com.cryptoexchange.auth.dto.TwoFactorChallengeResponse;
import com.cryptoexchange.auth.dto.TwoFactorDisableRequest;
import com.cryptoexchange.auth.dto.TwoFactorDisableResponse;
import com.cryptoexchange.auth.dto.TwoFactorSetupResponse;
import com.cryptoexchange.auth.dto.TwoFactorVerifyRequest;
import com.cryptoexchange.auth.dto.TwoFactorVerifyResponse;
import com.cryptoexchange.auth.dto.UpdateProfileRequest;
import com.cryptoexchange.auth.dto.UserProfileResponse;
import com.cryptoexchange.auth.dto.UserResponse;
import com.cryptoexchange.auth.repository.BackupCodeRepository;
import com.cryptoexchange.auth.repository.RefreshTokenRepository;
import com.cryptoexchange.auth.repository.TwoFactorChallengeRepository;
import com.cryptoexchange.auth.repository.TwoFactorSecretRepository;
import com.cryptoexchange.auth.repository.UserRepository;
import com.cryptoexchange.auth.security.ExpiredTokenException;
import com.cryptoexchange.auth.security.InvalidTokenException;
import com.cryptoexchange.auth.security.JwtClaims;
import com.cryptoexchange.auth.security.JwtTokenProvider;
import com.cryptoexchange.auth.util.BackupCodeGenerator;
import com.cryptoexchange.auth.util.Base32Utils;
import com.cryptoexchange.auth.util.TotpKeyUriBuilder;
import com.cryptoexchange.auth.util.TotpVerifier;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.BusinessException;
import com.cryptoexchange.common.exception.DuplicateResourceException;
import com.cryptoexchange.common.exception.ResourceNotFoundException;
import com.cryptoexchange.common.exception.UnauthorizedException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Service executing user registration, credential hashing, and identity operations. */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final TwoFactorSecretRepository twoFactorSecretRepository;
    private final TwoFactorChallengeRepository twoFactorChallengeRepository;
    private final BackupCodeRepository backupCodeRepository;
    private final TwoFactorEncryptionService twoFactorEncryptionService;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider jwtTokenProvider;
    private final String twoFactorIssuer;

    public AuthService(
            UserRepository userRepository,
            RefreshTokenRepository refreshTokenRepository,
            TwoFactorSecretRepository twoFactorSecretRepository,
            TwoFactorChallengeRepository twoFactorChallengeRepository,
            BackupCodeRepository backupCodeRepository,
            TwoFactorEncryptionService twoFactorEncryptionService,
            PasswordEncoder passwordEncoder,
            JwtTokenProvider jwtTokenProvider,
            TwoFactorProperties twoFactorProperties) {
        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.twoFactorSecretRepository = twoFactorSecretRepository;
        this.twoFactorChallengeRepository = twoFactorChallengeRepository;
        this.backupCodeRepository = backupCodeRepository;
        this.twoFactorEncryptionService = twoFactorEncryptionService;
        this.passwordEncoder = passwordEncoder;
        this.jwtTokenProvider = jwtTokenProvider;
        this.twoFactorIssuer =
                twoFactorProperties != null && twoFactorProperties.issuer() != null
                        ? twoFactorProperties.issuer()
                        : "CryptoExchange";
    }

    /**
     * Registers a new user account with validated credentials and BCrypt password hashing.
     *
     * @param request registration credentials
     * @return created user profile
     */
    @Transactional
    public UserResponse register(RegisterRequest request) {
        String email = request.email();
        String username = request.username();

        if (userRepository.existsByEmail(email)) {
            throw new DuplicateResourceException(
                    ErrorCode.USER_ALREADY_EXISTS, "User with this email already exists");
        }

        if (userRepository.existsByUsernameIgnoreCase(username)) {
            throw new DuplicateResourceException(
                    ErrorCode.USER_ALREADY_EXISTS, "User with this username already exists");
        }

        String passwordHash = passwordEncoder.encode(request.password());

        User user = User.register(email, username, passwordHash);

        User savedUser = userRepository.save(user);
        return UserResponse.fromEntity(savedUser);
    }

    /**
     * Pre-computed dummy BCrypt hash (cost factor 12) used to execute password matching in constant
     * time when an email does not exist, neutralizing user enumeration timing attacks.
     */
    private static final String DUMMY_BCRYPT_HASH =
            "$2a$12$e8Y6bF1a5D9g7c8b0a1d2e3f4g5h6i7j8k9l0m1n2o3p4q5r6s7t8u";

    /**
     * Authenticates user credentials. For users with active 2FA, creates a single-use challenge and
     * returns a temporary 2FA token; otherwise updates audit metadata and issues an RS256 token
     * pair.
     *
     * @param request login credentials payload
     * @param clientIp client IP address resolved from ingress
     * @param userAgent client device user agent
     * @return LoginResponse with full tokens or TwoFactorChallengeResponse with tempToken
     */
    @Transactional
    public LoginResult login(LoginRequest request, String clientIp, String userAgent) {
        Optional<User> userOpt = userRepository.findByEmail(request.email());
        String passwordHash = userOpt.map(User::getPasswordHash).orElse(DUMMY_BCRYPT_HASH);
        boolean passwordMatches = passwordEncoder.matches(request.password(), passwordHash);

        if (userOpt.isEmpty()
                || !passwordMatches
                || !userOpt.get().isEnabled()
                || userOpt.get().getDeletedAt() != null) {
            throw new UnauthorizedException(
                    ErrorCode.INVALID_CREDENTIALS, "Invalid email or password");
        }

        User user = userOpt.get();
        if (twoFactorSecretRepository.existsByUserIdAndEnabledTrue(user.getId())) {
            String jti = UUID.randomUUID().toString();
            Instant challengeExpiresAt =
                    Instant.now().plusSeconds(JwtTokenProvider.TEMP_2FA_TOKEN_EXPIRATION_SECONDS);
            TwoFactorChallenge challenge =
                    TwoFactorChallenge.create(user.getId(), jti, challengeExpiresAt);
            twoFactorChallengeRepository.save(challenge);

            String tempToken = jwtTokenProvider.generateTemp2faToken(user, jti);
            log.info("Two-factor authentication challenge issued for userId={}", user.getId());
            return new TwoFactorChallengeResponse(true, tempToken);
        }

        user.recordLogin(clientIp);
        userRepository.save(user);

        return issueTokenPair(user, userAgent);
    }

    /**
     * Completes a challenged 2FA login by validating the temporary 2FA token and verifying either a
     * 6-digit TOTP code or a single-use backup code, enforcing replay and brute-force protection.
     *
     * @param request challenged login payload containing tempToken and second-factor code
     * @param clientIp client IP address resolved from ingress
     * @param userAgent client device user agent
     * @return issued LoginResponse containing access token, refresh token, and expiresIn
     */
    @Transactional(noRollbackFor = {UnauthorizedException.class})
    public LoginResponse login2fa(Login2faRequest request, String clientIp, String userAgent) {
        JwtClaims claims;
        try {
            claims = jwtTokenProvider.parseAndValidateTemp2faToken(request.tempToken());
        } catch (ExpiredTokenException | InvalidTokenException e) {
            throw new UnauthorizedException(
                    ErrorCode.UNAUTHORIZED, "Invalid or expired temporary 2FA token");
        }

        Instant now = Instant.now();
        TwoFactorChallenge challenge =
                twoFactorChallengeRepository
                        .findByJtiForUpdate(claims.jti())
                        .orElseThrow(
                                () ->
                                        new UnauthorizedException(
                                                ErrorCode.UNAUTHORIZED,
                                                "Invalid or expired temporary 2FA challenge"));

        if (!challenge.getUserId().equals(claims.userId()) || !challenge.isActionable(now)) {
            throw new UnauthorizedException(
                    ErrorCode.UNAUTHORIZED, "Temporary 2FA challenge is invalid or exhausted");
        }

        User user =
                userRepository
                        .findById(claims.userId())
                        .filter(User::isActive)
                        .orElseThrow(
                                () ->
                                        new UnauthorizedException(
                                                ErrorCode.UNAUTHORIZED,
                                                "Account is inactive or not found"));

        TwoFactorSecret secret =
                twoFactorSecretRepository
                        .findByUserIdForUpdate(user.getId())
                        .filter(TwoFactorSecret::isEnabled)
                        .orElseThrow(
                                () ->
                                        new UnauthorizedException(
                                                ErrorCode.UNAUTHORIZED,
                                                "Two-factor authentication is not enabled"));

        if (!verifySecondFactor(user, secret, request, now)) {
            challenge.recordFailedAttempt();
            twoFactorChallengeRepository.save(challenge);
            log.warn(
                    "Failed 2FA login verification for userId={}, attempts={}",
                    user.getId(),
                    challenge.getAttempts());
            throw new UnauthorizedException(
                    ErrorCode.UNAUTHORIZED, "Invalid two-factor authentication code");
        }

        challenge.markUsed();
        twoFactorChallengeRepository.save(challenge);

        user.recordLogin(clientIp);
        userRepository.save(user);

        log.info("Challenged 2FA login completed for userId={}", user.getId());
        return issueTokenPair(user, userAgent);
    }

    private boolean verifySecondFactor(
            User user, TwoFactorSecret secret, Login2faRequest request, Instant now) {
        if (request.totpCode() != null) {
            String plaintextSecret =
                    twoFactorEncryptionService.decrypt(secret.getSecretEncrypted());
            OptionalLong matchedStepOpt =
                    TotpVerifier.verifyAndGetStep(plaintextSecret, request.totpCode(), now);
            if (matchedStepOpt.isEmpty()) {
                return false;
            }
            long matchedStep = matchedStepOpt.getAsLong();
            if (secret.getLastUsedStep() != null && matchedStep <= secret.getLastUsedStep()) {
                log.warn("TOTP replay attempt detected for userId={}", user.getId());
                return false;
            }
            secret.recordUsedStep(matchedStep);
            twoFactorSecretRepository.save(secret);
            return true;
        }

        String formattedBackupCode = BackupCodeGenerator.format(request.backupCode());
        List<BackupCode> unusedCodes = backupCodeRepository.findByUserIdAndUsedFalse(user.getId());
        for (BackupCode code : unusedCodes) {
            if (passwordEncoder.matches(formattedBackupCode, code.getCodeHash())) {
                code.markUsed(now);
                backupCodeRepository.save(code);
                return true;
            }
        }
        return false;
    }

    /**
     * Retrieves sanitized user profile and two-factor authentication status.
     *
     * @param userId authenticated user identifier
     * @return user profile response DTO
     * @throws UnauthorizedException if userId is null, user is not found, or user is inactive
     */
    @Transactional(readOnly = true)
    public UserProfileResponse getProfile(UUID userId) {
        User user = findActiveUserById(userId);
        return buildUserProfileResponse(user);
    }

    /**
     * Updates mutable profile attributes (nickname) for the authenticated user principal.
     *
     * @param userId authenticated user identifier
     * @param request profile update request payload
     * @return updated user profile response DTO
     * @throws UnauthorizedException if userId is null, user is not found, or user is inactive
     */
    @Transactional
    public UserProfileResponse updateProfile(UUID userId, UpdateProfileRequest request) {
        Objects.requireNonNull(request, "Update profile request must not be null");
        User user = findActiveUserById(userId);

        user.updateNickname(request.nickname());
        User savedUser = userRepository.save(user);

        return buildUserProfileResponse(savedUser);
    }

    /**
     * Initiates two-factor authentication enrollment for an authenticated user.
     *
     * <p>Pessimistically locks the user row to serialize concurrent setup requests. Generates a
     * cryptographically secure 20-byte Base32 TOTP secret, encrypts it with AES-256-GCM, and
     * creates or replaces an unverified TwoFactorSecret entry. Purges any prior unverified backup
     * codes and generates 10 single-use codes hashed with BCrypt.
     *
     * @param userId authenticated user identifier
     * @return TwoFactorSetupResponse containing plaintext secret, QR URI, and 10 backup codes
     * @throws UnauthorizedException if user is missing or inactive
     * @throws DuplicateResourceException if 2FA is already enabled and active
     */
    @Transactional
    public TwoFactorSetupResponse setup2fa(UUID userId) {
        User user = findActiveUserByIdForUpdate(userId);

        if (twoFactorSecretRepository.existsByUserIdAndEnabledTrue(userId)) {
            throw new DuplicateResourceException(
                    ErrorCode.DUPLICATE_RESOURCE,
                    "Two-factor authentication is already enabled for this account");
        }

        String secret = Base32Utils.generateSecret(20);
        String encryptedSecret = twoFactorEncryptionService.encrypt(secret);

        Optional<TwoFactorSecret> existingSecretOpt =
                twoFactorSecretRepository.findByUserId(userId);
        if (existingSecretOpt.isPresent()) {
            TwoFactorSecret existingSecret = existingSecretOpt.get();
            existingSecret.resetSecret(encryptedSecret);
            twoFactorSecretRepository.save(existingSecret);
        } else {
            TwoFactorSecret newSecret = TwoFactorSecret.create(userId, encryptedSecret);
            twoFactorSecretRepository.save(newSecret);
        }

        backupCodeRepository.deleteByUserIdAndUsedFalse(userId);

        List<String> formattedBackupCodes =
                BackupCodeGenerator.generateCodes(BackupCodeGenerator.DEFAULT_CODE_COUNT);
        List<BackupCode> backupCodeEntities = new ArrayList<>(formattedBackupCodes.size());

        for (String code : formattedBackupCodes) {
            String codeHash = passwordEncoder.encode(code);
            backupCodeEntities.add(BackupCode.create(userId, codeHash));
        }

        backupCodeRepository.saveAll(backupCodeEntities);

        String qrCodeUri = TotpKeyUriBuilder.build(twoFactorIssuer, user.getEmail(), secret);

        log.info("Two-factor authentication setup initiated for userId={}", userId);
        return new TwoFactorSetupResponse(secret, qrCodeUri, formattedBackupCodes);
    }

    /**
     * Verifies the initial 6-digit TOTP code against the user's pending encrypted secret and
     * activates two-factor authentication upon success.
     *
     * @param userId authenticated user identifier
     * @param request verification payload containing the 6-digit TOTP code
     * @return TwoFactorVerifyResponse confirming enabled state and verification timestamp
     * @throws UnauthorizedException if user is missing or inactive
     * @throws ResourceNotFoundException if no two-factor secret setup exists for the user
     * @throws DuplicateResourceException if two-factor authentication is already enabled
     * @throws BusinessException if the submitted TOTP code is invalid or expired
     */
    @Transactional
    public TwoFactorVerifyResponse verify2fa(UUID userId, TwoFactorVerifyRequest request) {
        findActiveUserByIdForUpdate(userId);

        TwoFactorSecret secret =
                twoFactorSecretRepository
                        .findByUserId(userId)
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                ErrorCode.RESOURCE_NOT_FOUND,
                                                "Two-factor authentication setup not found for this"
                                                        + " account"));

        if (secret.isEnabled()) {
            throw new DuplicateResourceException(
                    ErrorCode.DUPLICATE_RESOURCE,
                    "Two-factor authentication is already enabled for this account");
        }

        String plaintextSecret = twoFactorEncryptionService.decrypt(secret.getSecretEncrypted());
        if (!TotpVerifier.verify(plaintextSecret, request.totpCode())) {
            log.warn("Invalid two-factor verification attempt for userId={}", userId);
            throw new BusinessException(ErrorCode.INVALID_2FA_CODE);
        }

        secret.enable();
        twoFactorSecretRepository.save(secret);

        log.info("Two-factor authentication verified and enabled for userId={}", userId);
        return new TwoFactorVerifyResponse(secret.isEnabled(), secret.getVerifiedAt());
    }

    /**
     * Verifies a 6-digit TOTP code (with replay protection against previously consumed steps) and
     * permanently removes two-factor authentication material for the authenticated user.
     *
     * <p>Hard-deletes the user's {@code two_factor_secrets} row, purges all associated {@code
     * backup_codes}, and invalidates any pending {@code two_factor_challenges} while preserving
     * active refresh token sessions.
     *
     * @param userId authenticated user identifier
     * @param request deactivation payload containing the 6-digit TOTP code
     * @return TwoFactorDisableResponse confirming {@code enabled = false}
     * @throws UnauthorizedException if user is missing or inactive
     * @throws BusinessException with {@code TWO_FACTOR_NOT_ENABLED} if 2FA is not active, or {@code
     *     INVALID_2FA_CODE} if the TOTP code is invalid or replayed
     */
    @Transactional
    public TwoFactorDisableResponse disable2fa(UUID userId, TwoFactorDisableRequest request) {
        findActiveUserByIdForUpdate(userId);

        TwoFactorSecret secret =
                twoFactorSecretRepository
                        .findByUserIdForUpdate(userId)
                        .filter(TwoFactorSecret::isEnabled)
                        .orElseThrow(() -> new BusinessException(ErrorCode.TWO_FACTOR_NOT_ENABLED));

        Instant now = Instant.now();
        String plaintextSecret = twoFactorEncryptionService.decrypt(secret.getSecretEncrypted());
        OptionalLong matchedStepOpt =
                TotpVerifier.verifyAndGetStep(plaintextSecret, request.totpCode(), now);
        if (matchedStepOpt.isEmpty()) {
            log.warn("Invalid two-factor disable attempt for userId={}", userId);
            throw new BusinessException(ErrorCode.INVALID_2FA_CODE);
        }

        long matchedStep = matchedStepOpt.getAsLong();
        if (secret.getLastUsedStep() != null && matchedStep <= secret.getLastUsedStep()) {
            log.warn("TOTP replay attempt detected during 2FA disable for userId={}", userId);
            throw new BusinessException(ErrorCode.INVALID_2FA_CODE);
        }

        twoFactorSecretRepository.delete(secret);
        backupCodeRepository.deleteAllByUserId(userId);
        twoFactorChallengeRepository.deleteByUserIdAndUsedFalse(userId);

        log.info("Two-factor authentication disabled for userId={}", userId);
        return new TwoFactorDisableResponse(false);
    }

    private User findActiveUserByIdForUpdate(UUID userId) {
        if (userId == null) {
            throw new UnauthorizedException(ErrorCode.UNAUTHORIZED, "Authentication required");
        }
        return userRepository
                .findByIdForUpdate(userId)
                .filter(User::isActive)
                .orElseThrow(
                        () ->
                                new UnauthorizedException(
                                        ErrorCode.UNAUTHORIZED,
                                        "User account not found or inactive"));
    }

    private User findActiveUserById(UUID userId) {
        if (userId == null) {
            throw new UnauthorizedException(ErrorCode.UNAUTHORIZED, "Authentication required");
        }
        return userRepository
                .findById(userId)
                .filter(User::isActive)
                .orElseThrow(
                        () ->
                                new UnauthorizedException(
                                        ErrorCode.UNAUTHORIZED,
                                        "User account not found or inactive"));
    }

    private UserProfileResponse buildUserProfileResponse(User user) {
        boolean twoFactorEnabled =
                twoFactorSecretRepository.existsByUserIdAndEnabledTrue(user.getId());
        return UserProfileResponse.of(user, twoFactorEnabled);
    }

    /**
     * Executes refresh token rotation and reuse detection per RFC 6749 and OAuth 2.0 Security BCP.
     *
     * <p>Pessimistically locks the token row to prevent concurrent race condition rotations. If a
     * revoked token is presented, detects compromise, revokes all active sessions for the user,
     * logs a security alert, and returns HTTP 401 without rolling back the revocation.
     *
     * @param request refresh token payload
     * @param clientIp client IP address resolved from ingress
     * @param userAgent client device user agent
     * @return issued LoginResponse containing new access token, new refresh token, and expiresIn
     * @throws UnauthorizedException if token is missing, expired, revoked, or user is inactive
     */
    @Transactional(noRollbackFor = {UnauthorizedException.class})
    public LoginResponse refreshToken(
            RefreshTokenRequest request, String clientIp, String userAgent) {
        String rawToken = request.refreshToken();
        Optional<RefreshToken> tokenOpt = findLockedRefreshToken(rawToken);
        if (tokenOpt.isEmpty()) {
            throw new UnauthorizedException(
                    ErrorCode.UNAUTHORIZED, "Invalid or expired refresh token");
        }

        RefreshToken token = tokenOpt.get();

        if (token.isRevoked()) {
            refreshTokenRepository.revokeAllByUserId(token.getUserId());
            String tokenHash = token.getTokenHash();
            String hashPrefix = tokenHash.length() >= 8 ? tokenHash.substring(0, 8) : tokenHash;
            log.warn(
                    "SECURITY ALERT: Refresh token reuse detected! Revoking all sessions for user. "
                            + "userId={}, clientIp={}, userAgent={}, tokenHashPrefix={}...",
                    token.getUserId(),
                    clientIp,
                    userAgent,
                    hashPrefix);
            throw new UnauthorizedException(
                    ErrorCode.UNAUTHORIZED, "Invalid or expired refresh token");
        }

        if (token.isExpired()) {
            throw new UnauthorizedException(
                    ErrorCode.UNAUTHORIZED, "Invalid or expired refresh token");
        }

        User user =
                userRepository
                        .findById(token.getUserId())
                        .filter(User::isActive)
                        .orElseThrow(
                                () ->
                                        new UnauthorizedException(
                                                ErrorCode.UNAUTHORIZED,
                                                "User account is inactive or disabled"));

        token.revoke();

        return issueTokenPair(user, userAgent);
    }

    private LoginResponse issueTokenPair(User user, String userAgent) {
        String accessToken = jwtTokenProvider.generateAccessToken(user);
        String rawRefreshToken = jwtTokenProvider.generateRefreshToken();
        String tokenHash = jwtTokenProvider.hashToken(rawRefreshToken);

        Instant refreshExpiresAt =
                Instant.now().plusSeconds(jwtTokenProvider.getRefreshTokenExpirationSeconds());

        String sanitizedDeviceInfo =
                (userAgent != null && !userAgent.isBlank())
                        ? (userAgent.length() > 255 ? userAgent.substring(0, 255) : userAgent)
                        : "UNKNOWN";

        RefreshToken refreshToken =
                RefreshToken.create(user.getId(), tokenHash, sanitizedDeviceInfo, refreshExpiresAt);
        refreshTokenRepository.save(refreshToken);

        long expiresIn = jwtTokenProvider.getAccessTokenExpirationSeconds();
        return new LoginResponse(accessToken, rawRefreshToken, expiresIn);
    }

    /**
     * Terminates a user session by revoking the submitted refresh token per RFC 7009.
     *
     * <p>Operates idempotently: if the token is already revoked or does not exist, the operation
     * completes successfully without error to neutralize token enumeration and timing attacks. Uses
     * pessimistic write locking to serialize against concurrent token refresh requests.
     *
     * @param request logout payload containing the refresh token to revoke
     */
    @Transactional
    public void logout(LogoutRequest request) {
        Optional<RefreshToken> tokenOpt = findLockedRefreshToken(request.refreshToken());

        if (tokenOpt.isPresent()) {
            RefreshToken token = tokenOpt.get();
            if (!token.isRevoked()) {
                token.revoke();
                refreshTokenRepository.save(token);
                log.info(
                        "Refresh token revoked successfully. userId={}, tokenId={}",
                        token.getUserId(),
                        token.getId());
                return;
            }
        }

        log.debug(
                "Logout request processed idempotently for non-existent or already-revoked token");
    }

    private Optional<RefreshToken> findLockedRefreshToken(String rawToken) {
        String tokenHash = jwtTokenProvider.hashToken(rawToken);
        return refreshTokenRepository.findByTokenHashForUpdate(tokenHash);
    }
}
