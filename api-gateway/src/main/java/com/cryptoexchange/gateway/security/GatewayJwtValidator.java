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
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Validates RS256 JWT access tokens across API Gateway ingress and WebSocket authentication by
 * verifying RSA digital signatures, issuer, expiry, and essential identity claims.
 */
@Component
public final class GatewayJwtValidator {

    private static final String RSA_ALGORITHM = "RSA";
    private static final String ACCESS_TOKEN_TYPE = "ACCESS";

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
     * configured RSA public key 3. Configured issuer assertion ("crypto-exchange") 4. Non-null and
     * non-expired expiration timestamp (exp &gt; now) 5. Token type claim assertion ("ACCESS") 6.
     * Valid UUID subject claim (userId) 7. Non-blank role claim assertion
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

        UUID userId = UUID.fromString(claims.getSubject());
        String role = claims.get("role", String.class);

        return new GatewayJwtClaims(userId, role);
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

        if (claims.getExpiration() == null) {
            throw new InvalidTokenException("Missing expiration claim in access token");
        }

        String sub = claims.getSubject();
        if (sub == null || sub.isBlank()) {
            throw new InvalidTokenException("Missing subject claim in access token");
        }
        try {
            UUID.fromString(sub);
        } catch (IllegalArgumentException e) {
            throw new InvalidTokenException("Subject claim is not a valid UUID: " + sub);
        }

        String role = claims.get("role", String.class);
        if (role == null || role.isBlank()) {
            throw new InvalidTokenException("Missing or blank role claim in access token");
        }
    }

    private static PublicKey resolvePublicKey(GatewayJwtProperties properties) {
        if (properties == null
                || properties.publicKey() == null
                || properties.publicKey().isBlank()) {
            throw new IllegalStateException(
                    "RSA public key must be configured in jwt.public-key for JWT validation");
        }
        try {
            return loadPublicKeyFromPem(properties.publicKey());
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException(
                    "Failed to parse configured RSA public key for JWT validation", e);
        }
    }

    private static PublicKey loadPublicKeyFromPem(String pem) throws GeneralSecurityException {
        String clean = pem.replaceAll("-----[A-Z0-9 _]+-----", "").replaceAll("\\s+", "");
        byte[] pubBytes = Base64.getDecoder().decode(clean);
        KeyFactory kf = KeyFactory.getInstance(RSA_ALGORITHM);
        return kf.generatePublic(new X509EncodedKeySpec(pubBytes));
    }
}
