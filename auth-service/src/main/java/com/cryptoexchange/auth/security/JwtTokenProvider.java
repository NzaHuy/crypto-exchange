package com.cryptoexchange.auth.security;

import com.cryptoexchange.auth.config.JwtProperties;
import com.cryptoexchange.auth.domain.User;
import com.cryptoexchange.auth.domain.UserRole;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.Header;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.HexFormat;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Manages RS256 token issuance, cryptographic verification keys, and SHA-256 token hashing. */
@Component
public final class JwtTokenProvider {

    public static final long TEMP_2FA_TOKEN_EXPIRATION_SECONDS = 300L;
    private static final String TOKEN_TYPE_ACCESS = "ACCESS";
    private static final String TOKEN_TYPE_TEMP_2FA = "TEMP_2FA";

    private static final Logger log = LoggerFactory.getLogger(JwtTokenProvider.class);
    private static final String RSA_ALGORITHM = "RSA";
    private static final String SHA256_ALGORITHM = "SHA-256";
    private static final int RSA_KEY_SIZE = 2048;
    private static final int REFRESH_TOKEN_ENTROPY_BYTES = 32;

    private final JwtProperties properties;
    private final PrivateKey privateKey;
    private final PublicKey publicKey;
    private final SecureRandom secureRandom;

    public JwtTokenProvider(JwtProperties properties) {
        this.properties = properties;
        this.secureRandom = new SecureRandom();

        KeyPair keyPair = resolveKeyPair(properties);
        this.privateKey = keyPair.getPrivate();
        this.publicKey = keyPair.getPublic();
    }

    /**
     * Issues an RS256-signed access token containing canonical user identity claims.
     *
     * @param user authenticated domain user
     * @return compact RS256 JWT string
     */
    public String generateAccessToken(User user) {
        return generateToken(
                user,
                TOKEN_TYPE_ACCESS,
                properties.accessTokenExpirationSeconds(),
                UUID.randomUUID().toString());
    }

    /**
     * Issues a short-lived RS256-signed temporary 2FA challenge token (5-minute TTL) bound to a
     * specific challenge {@code jti}.
     *
     * @param user user who passed primary credential verification
     * @param jti unique challenge identifier
     * @return compact RS256 JWT string with {@code type: TEMP_2FA}
     */
    public String generateTemp2faToken(User user, String jti) {
        return generateToken(user, TOKEN_TYPE_TEMP_2FA, TEMP_2FA_TOKEN_EXPIRATION_SECONDS, jti);
    }

    private String generateToken(User user, String type, long ttlSeconds, String jti) {
        Instant now = Instant.now();
        Instant expiry = now.plusSeconds(ttlSeconds);

        return Jwts.builder()
                .issuer(properties.issuer())
                .subject(user.getId().toString())
                .claim("role", user.getRole().name())
                .claim("type", type)
                .id(jti)
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiry))
                .signWith(privateKey, Jwts.SIG.RS256)
                .compact();
    }

    /**
     * Parses and cryptographically validates an RS256 access token against 6 mandatory security
     * invariants: 1. RS256 digital signature verification against exchange public key 2. Non-null
     * and valid token expiration timestamp 3. Configured issuer assertion ("crypto-exchange") 4.
     * Token type claim assertion ("ACCESS") 5. Valid UUID user ID subject 6. Valid UserRole
     * enumeration
     *
     * @param token compact JWT string
     * @return verified and sanitized JwtClaims
     * @throws ExpiredTokenException if the token has expired
     * @throws InvalidTokenException if the token is invalid, forged, tampered, or violates
     *     invariants
     */
    public JwtClaims parseAndValidateAccessToken(String token) {
        return parseAndValidateToken(token, TOKEN_TYPE_ACCESS);
    }

    /**
     * Parses and cryptographically validates an RS256 temporary 2FA token ({@code type: TEMP_2FA})
     * and verifies it carries a non-blank {@code jti} claim.
     *
     * @param token compact temporary 2FA JWT string
     * @return verified JwtClaims including {@code userId} and {@code jti}
     * @throws ExpiredTokenException if the token has expired
     * @throws InvalidTokenException if the token is invalid, wrong type, or missing {@code jti}
     */
    public JwtClaims parseAndValidateTemp2faToken(String token) {
        JwtClaims claims = parseAndValidateToken(token, TOKEN_TYPE_TEMP_2FA);
        if (claims.jti() == null || claims.jti().isBlank()) {
            throw new InvalidTokenException("Missing jti claim in temporary 2FA token");
        }
        return claims;
    }

    private JwtClaims parseAndValidateToken(String token, String expectedType) {
        if (token == null || token.isBlank()) {
            throw new InvalidTokenException("Token must not be null or blank");
        }

        Jws<Claims> jws;
        try {
            jws = Jwts.parser().verifyWith(publicKey).build().parseSignedClaims(token.trim());
        } catch (ExpiredJwtException e) {
            validateHeaderAndClaims(e.getHeader(), e.getClaims(), expectedType);
            throw new ExpiredTokenException("Token has expired: " + e.getMessage(), e);
        } catch (JwtException | IllegalArgumentException e) {
            throw new InvalidTokenException(
                    "Invalid JWT signature or structure: " + e.getMessage(), e);
        }

        Claims claims = jws.getPayload();
        validateHeaderAndClaims(jws.getHeader(), claims, expectedType);

        UUID userId = UUID.fromString(claims.getSubject());
        UserRole role = UserRole.valueOf(claims.get("role", String.class));

        Date expiration = claims.getExpiration();
        if (expiration == null) {
            String tokenKind =
                    TOKEN_TYPE_ACCESS.equals(expectedType) ? "access token" : "temporary 2FA token";
            throw new InvalidTokenException("Missing expiration claim in " + tokenKind);
        }

        String jti = claims.getId();

        return new JwtClaims(userId, role, jti, expiration.toInstant());
    }

    private void validateHeaderAndClaims(Header header, Claims claims, String expectedType) {
        String algorithm = header != null ? header.getAlgorithm() : null;
        if (!"RS256".equals(algorithm)) {
            throw new InvalidTokenException(
                    "Unsupported algorithm: expected RS256 but got " + algorithm);
        }

        if (claims == null) {
            throw new InvalidTokenException("Missing claims payload in token");
        }

        String issuer = claims.getIssuer();
        if (issuer == null || !issuer.equals(properties.issuer())) {
            throw new InvalidTokenException(
                    "Issuer mismatch: expected " + properties.issuer() + " but got " + issuer);
        }

        String type = claims.get("type", String.class);
        if (!expectedType.equals(type)) {
            throw new InvalidTokenException(
                    "Invalid token type: expected " + expectedType + " but got " + type);
        }

        String sub = claims.getSubject();
        if (sub == null || sub.isBlank()) {
            throw new InvalidTokenException("Missing subject claim in access token");
        }

        try {
            UUID.fromString(sub);
        } catch (IllegalArgumentException e) {
            throw new InvalidTokenException("Invalid user ID in subject claim: " + sub, e);
        }

        String roleStr = claims.get("role", String.class);
        if (roleStr == null || roleStr.isBlank()) {
            throw new InvalidTokenException("Missing role claim in access token");
        }

        try {
            UserRole.valueOf(roleStr);
        } catch (IllegalArgumentException e) {
            throw new InvalidTokenException("Invalid role claim: " + roleStr, e);
        }
    }

    /**
     * Generates a high-entropy cryptographically random opaque refresh token string.
     *
     * @return URL-safe Base64 encoded token string
     */
    public String generateRefreshToken() {
        byte[] randomBytes = new byte[REFRESH_TOKEN_ENTROPY_BYTES];
        secureRandom.nextBytes(randomBytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
    }

    /**
     * Computes a deterministic SHA-256 hexadecimal hash of the supplied token string.
     *
     * @param token raw token value
     * @return 64-character lowercase hex digest
     */
    public String hashToken(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance(SHA256_ALGORITHM);
            byte[] hash = digest.digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 digest algorithm unavailable in runtime", e);
        }
    }

    public PublicKey getPublicKey() {
        return publicKey;
    }

    public long getAccessTokenExpirationSeconds() {
        return properties.accessTokenExpirationSeconds();
    }

    public long getRefreshTokenExpirationSeconds() {
        return properties.refreshTokenExpirationSeconds();
    }

    private static KeyPair resolveKeyPair(JwtProperties properties) {
        String privPem = properties.privateKey();
        String pubPem = properties.publicKey();

        boolean hasPriv = privPem != null && !privPem.isBlank();
        boolean hasPub = pubPem != null && !pubPem.isBlank();

        if (hasPriv || hasPub) {
            if (!hasPriv || !hasPub) {
                throw new IllegalStateException(
                        "Both jwt.private-key and jwt.public-key must be configured together");
            }
            try {
                return loadFromPem(privPem, pubPem);
            } catch (GeneralSecurityException | IllegalArgumentException e) {
                throw new IllegalStateException(
                        "Failed to parse configured RSA PEM keys for JWT signing", e);
            }
        }

        log.warn(
                "No RSA keys configured for JWT. Generating ephemeral in-memory 2048-bit RSA key pair for development/testing.");
        return generateEphemeralKeyPair();
    }

    private static KeyPair loadFromPem(String privateKeyPem, String publicKeyPem)
            throws GeneralSecurityException {
        KeyFactory kf = KeyFactory.getInstance(RSA_ALGORITHM);

        byte[] privBytes = decodePem(privateKeyPem);
        PrivateKey priv = kf.generatePrivate(new PKCS8EncodedKeySpec(privBytes));

        byte[] pubBytes = decodePem(publicKeyPem);
        PublicKey pub = kf.generatePublic(new X509EncodedKeySpec(pubBytes));

        return new KeyPair(pub, priv);
    }

    private static byte[] decodePem(String pem) {
        String clean = pem.replaceAll("-----[A-Z0-9 _]+-----", "").replaceAll("\\s+", "");
        return Base64.getDecoder().decode(clean);
    }

    private static KeyPair generateEphemeralKeyPair() {
        try {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance(RSA_ALGORITHM);
            kpg.initialize(RSA_KEY_SIZE);
            return kpg.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("RSA key generator unavailable in runtime", e);
        }
    }
}
