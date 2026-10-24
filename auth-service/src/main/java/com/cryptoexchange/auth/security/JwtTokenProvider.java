package com.cryptoexchange.auth.security;

import com.cryptoexchange.auth.config.JwtProperties;
import com.cryptoexchange.auth.domain.User;
import com.cryptoexchange.auth.domain.UserRole;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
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
        Instant now = Instant.now();
        Instant expiry = now.plusSeconds(properties.accessTokenExpirationSeconds());
        String jti = UUID.randomUUID().toString();

        return Jwts.builder()
                .issuer(properties.issuer())
                .subject(user.getId().toString())
                .claim("role", user.getRole().name())
                .claim("type", "ACCESS")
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
        if (token == null || token.isBlank()) {
            throw new InvalidTokenException("Access token must not be null or blank");
        }

        Jws<Claims> jws;
        try {
            jws = Jwts.parser().verifyWith(publicKey).build().parseSignedClaims(token.trim());
        } catch (ExpiredJwtException e) {
            Claims claims = e.getClaims();
            String algorithm = e.getHeader() != null ? e.getHeader().getAlgorithm() : null;
            if (!"RS256".equals(algorithm)) {
                throw new InvalidTokenException(
                        "Unsupported algorithm in expired token: expected RS256 but got "
                                + algorithm,
                        e);
            }
            if (claims == null
                    || !properties.issuer().equals(claims.getIssuer())
                    || !"ACCESS".equals(claims.get("type", String.class))) {
                throw new InvalidTokenException(
                        "Expired token failed required claims validation", e);
            }
            throw new ExpiredTokenException("Access token has expired: " + e.getMessage(), e);
        } catch (JwtException | IllegalArgumentException e) {
            throw new InvalidTokenException(
                    "Invalid JWT signature or structure: " + e.getMessage(), e);
        }

        Claims claims = jws.getPayload();

        String algorithm = jws.getHeader().getAlgorithm();
        if (!"RS256".equals(algorithm)) {
            throw new InvalidTokenException(
                    "Unsupported algorithm: expected RS256 but got " + algorithm);
        }

        String issuer = claims.getIssuer();
        if (issuer == null || !issuer.equals(properties.issuer())) {
            throw new InvalidTokenException(
                    "Issuer mismatch: expected " + properties.issuer() + " but got " + issuer);
        }

        String type = claims.get("type", String.class);
        if (!"ACCESS".equals(type)) {
            throw new InvalidTokenException("Invalid token type: expected ACCESS but got " + type);
        }

        String sub = claims.getSubject();
        if (sub == null || sub.isBlank()) {
            throw new InvalidTokenException("Missing subject claim in access token");
        }

        UUID userId;
        try {
            userId = UUID.fromString(sub);
        } catch (IllegalArgumentException e) {
            throw new InvalidTokenException("Invalid user ID in subject claim: " + sub, e);
        }

        String roleStr = claims.get("role", String.class);
        if (roleStr == null || roleStr.isBlank()) {
            throw new InvalidTokenException("Missing role claim in access token");
        }

        UserRole role;
        try {
            role = UserRole.valueOf(roleStr);
        } catch (IllegalArgumentException e) {
            throw new InvalidTokenException("Invalid role claim: " + roleStr, e);
        }

        Date expiration = claims.getExpiration();
        if (expiration == null) {
            throw new InvalidTokenException("Missing expiration claim in access token");
        }

        String jti = claims.getId();

        return new JwtClaims(userId, role, jti, expiration.toInstant());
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
