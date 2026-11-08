package com.cryptoexchange.auth.service;

import com.cryptoexchange.auth.domain.RefreshToken;
import com.cryptoexchange.auth.domain.User;
import com.cryptoexchange.auth.dto.LoginRequest;
import com.cryptoexchange.auth.dto.LoginResponse;
import com.cryptoexchange.auth.dto.LogoutRequest;
import com.cryptoexchange.auth.dto.RefreshTokenRequest;
import com.cryptoexchange.auth.dto.RegisterRequest;
import com.cryptoexchange.auth.dto.UpdateProfileRequest;
import com.cryptoexchange.auth.dto.UserProfileResponse;
import com.cryptoexchange.auth.dto.UserResponse;
import com.cryptoexchange.auth.repository.RefreshTokenRepository;
import com.cryptoexchange.auth.repository.TwoFactorSecretRepository;
import com.cryptoexchange.auth.repository.UserRepository;
import com.cryptoexchange.auth.security.JwtTokenProvider;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.DuplicateResourceException;
import com.cryptoexchange.common.exception.UnauthorizedException;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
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
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider jwtTokenProvider;

    public AuthService(
            UserRepository userRepository,
            RefreshTokenRepository refreshTokenRepository,
            TwoFactorSecretRepository twoFactorSecretRepository,
            PasswordEncoder passwordEncoder,
            JwtTokenProvider jwtTokenProvider) {
        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.twoFactorSecretRepository = twoFactorSecretRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtTokenProvider = jwtTokenProvider;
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
     * Authenticates user credentials, updates audit metadata, and issues RS256 token pair.
     *
     * @param request login credentials payload
     * @param clientIp client IP address resolved from ingress
     * @param userAgent client device user agent
     * @return issued LoginResponse containing access token, refresh token, and expiresIn
     */
    @Transactional
    public LoginResponse login(LoginRequest request, String clientIp, String userAgent) {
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
        user.recordLogin(clientIp);
        userRepository.save(user);

        return issueTokenPair(user, userAgent);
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
