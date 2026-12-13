package com.cryptoexchange.gateway.security;

import com.cryptoexchange.gateway.security.exception.ExpiredTokenException;
import com.cryptoexchange.gateway.security.exception.InvalidTokenException;
import com.cryptoexchange.gateway.websocket.config.GatewayJwtProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.Header;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Date;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Validates RS256 JWT access tokens across API Gateway ingress and WebSocket authentication by
 * verifying RSA digital signatures, issuer, expiry, and essential identity claims.
 */
@Component
public final class GatewayJwtValidator {

    private static final Logger log = LoggerFactory.getLogger(GatewayJwtValidator.class);
    private static final String RSA_ALGORITHM = "RSA";
    private static final int RSA_KEY_SIZE = 2048;
    private static final String ACCESS_TOKEN_TYPE = "ACCESS";
    private static final String DEFAULT_USER_ROLE = "ROLE_USER";

    private final PublicKey publicKey;
    private final String expectedIssuer;

    public GatewayJwtValidator(GatewayJwtProperties jwtProperties) {
        this.expectedIssuer =
                jwtProperties != null && jwtProperties.issuer() != null
                        ? jwtProperties.issuer()
                        : "crypto-exchange";
        this.publicKey = resolvePublicKey(jwtProperties);
    }

    /**
     * Parses and cryptographically validates an RS256 access token against mandatory security
     * invariants: 1. Non-null and non-blank token string 2. RS256 signature verification against
     * exchange public key 3. Configured issuer assertion ("crypto-exchange") 4. Valid expiration
     * timestamp (exp &gt; now) 5. Token type claim assertion ("ACCESS") 6. Non-blank subject claim
     * (userId) 7. Role claim assertion (defaults to ROLE_USER if absent)
     *
     * @param token compact JWT string
     * @return verified and sanitized GatewayJwtClaims
     * @throws ExpiredTokenException if the token has expired
     * @throws InvalidTokenException if the token is invalid, forged, tampered, or violates
     *     invariants
     */
    public GatewayJwtClaims parseAndValidateAccessToken(String token) {
        if (token == null || token.isBlank()) {
            throw new InvalidTokenException("Access token must not be null or blank");
        }

        Jws<Claims> jws;
        try {
            jws =
                    Jwts.parser()
                            .verifyWith(publicKey)
                            .requireIssuer(expectedIssuer)
                            .build()
                            .parseSignedClaims(token.trim());
        } catch (ExpiredJwtException e) {
            validateHeaderAndClaims(e.getHeader(), e.getClaims());
            throw new ExpiredTokenException("Access token has expired: " + e.getMessage(), e);
        } catch (JwtException | IllegalArgumentException e) {
            throw new InvalidTokenException(
                    "Invalid JWT signature or structure: " + e.getMessage(), e);
        }

        Claims claims = jws.getPayload();
        validateHeaderAndClaims(jws.getHeader(), claims);

        Date expiration = claims.getExpiration();
        if (expiration == null) {
            throw new InvalidTokenException("Missing expiration claim in access token");
        }

        String userId = claims.getSubject();
        String role = claims.get("role", String.class);
        if (role == null || role.isBlank()) {
            role = DEFAULT_USER_ROLE;
        }

        return new GatewayJwtClaims(userId, role, expiration.toInstant());
    }

    private void validateHeaderAndClaims(Header header, Claims claims) {
        String algorithm = header != null ? header.getAlgorithm() : null;
        if (!"RS256".equals(algorithm)) {
            throw new InvalidTokenException(
                    "Unsupported algorithm: expected RS256 but got " + algorithm);
        }

        if (claims == null) {
            throw new InvalidTokenException("Missing claims payload in token");
        }

        String issuer = claims.getIssuer();
        if (issuer == null || !issuer.equals(expectedIssuer)) {
            throw new InvalidTokenException(
                    "Issuer mismatch: expected " + expectedIssuer + " but got " + issuer);
        }

        String type = claims.get("type", String.class);
        if (!ACCESS_TOKEN_TYPE.equals(type)) {
            throw new InvalidTokenException(
                    "Invalid token type: expected " + ACCESS_TOKEN_TYPE + " but got " + type);
        }

        String sub = claims.getSubject();
        if (sub == null || sub.isBlank()) {
            throw new InvalidTokenException("Missing subject claim in access token");
        }
    }

    public PublicKey getPublicKey() {
        return publicKey;
    }

    private static PublicKey resolvePublicKey(GatewayJwtProperties properties) {
        if (properties != null
                && properties.publicKey() != null
                && !properties.publicKey().isBlank()) {
            try {
                return loadPublicKeyFromPem(properties.publicKey());
            } catch (GeneralSecurityException | IllegalArgumentException e) {
                throw new IllegalStateException(
                        "Failed to parse configured RSA public key for JWT validation", e);
            }
        }

        log.warn(
                "No RSA public key configured for JWT. Generating ephemeral in-memory 2048-bit"
                        + " RSA public key for development/testing.");
        try {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance(RSA_ALGORITHM);
            kpg.initialize(RSA_KEY_SIZE);
            return kpg.generateKeyPair().getPublic();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("RSA key generator unavailable in runtime", e);
        }
    }

    private static PublicKey loadPublicKeyFromPem(String pem) throws GeneralSecurityException {
        String clean = pem.replaceAll("-----[A-Z0-9 _]+-----", "").replaceAll("\\s+", "");
        byte[] pubBytes = Base64.getDecoder().decode(clean);
        KeyFactory kf = KeyFactory.getInstance(RSA_ALGORITHM);
        return kf.generatePublic(new X509EncodedKeySpec(pubBytes));
    }
}
