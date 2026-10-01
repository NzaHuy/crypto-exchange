package com.cryptoexchange.auth.security;

import com.cryptoexchange.auth.config.JwtProperties;
import com.cryptoexchange.auth.domain.User;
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

        byte[] privBytes =
                decodePem(
                        privateKeyPem, "-----BEGIN PRIVATE KEY-----", "-----END PRIVATE KEY-----");
        PrivateKey priv = kf.generatePrivate(new PKCS8EncodedKeySpec(privBytes));

        byte[] pubBytes =
                decodePem(publicKeyPem, "-----BEGIN PUBLIC KEY-----", "-----END PUBLIC KEY-----");
        PublicKey pub = kf.generatePublic(new X509EncodedKeySpec(pubBytes));

        return new KeyPair(pub, priv);
    }

    private static byte[] decodePem(String pem, String header, String footer) {
        String clean = pem.replace(header, "").replace(footer, "").replaceAll("\\s+", "");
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
