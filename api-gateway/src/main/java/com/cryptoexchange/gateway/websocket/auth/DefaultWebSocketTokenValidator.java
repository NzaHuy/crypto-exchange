package com.cryptoexchange.gateway.websocket.auth;

import com.cryptoexchange.gateway.websocket.config.GatewayJwtProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Validates WebSocket AUTH tokens by cryptographically verifying RS256 signatures against
 * configured RSA public keys, enforcing token expiration, subject claims, and access token type.
 */
@Component
public final class DefaultWebSocketTokenValidator implements WebSocketTokenValidator {

    private static final Logger log = LoggerFactory.getLogger(DefaultWebSocketTokenValidator.class);
    private static final String RSA_ALGORITHM = "RSA";
    private static final int RSA_KEY_SIZE = 2048;
    private static final String ACCESS_TOKEN_TYPE = "ACCESS";

    private final PublicKey publicKey;
    private final String expectedIssuer;

    public DefaultWebSocketTokenValidator(GatewayJwtProperties jwtProperties) {
        this.expectedIssuer =
                jwtProperties != null && jwtProperties.issuer() != null
                        ? jwtProperties.issuer()
                        : "crypto-exchange";
        this.publicKey = resolvePublicKey(jwtProperties);
    }

    @Override
    public Optional<String> validateAndExtractUserId(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }

        try {
            Claims claims =
                    Jwts.parser()
                            .verifyWith(publicKey)
                            .requireIssuer(expectedIssuer)
                            .build()
                            .parseSignedClaims(token.trim())
                            .getPayload();

            String tokenType = claims.get("type", String.class);
            if (!ACCESS_TOKEN_TYPE.equals(tokenType)) {
                log.debug(
                        "Token type claim is invalid: expected {}, got {}",
                        ACCESS_TOKEN_TYPE,
                        tokenType);
                return Optional.empty();
            }

            String sub = claims.getSubject();
            if (sub == null || sub.isBlank()) {
                log.debug("Token payload missing subject claim");
                return Optional.empty();
            }

            return Optional.of(sub);
        } catch (JwtException | IllegalArgumentException e) {
            log.debug("Failed to verify RS256 JWT token: {}", e.getMessage());
            return Optional.empty();
        }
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

    public static String toPem(PublicKey key) {
        return "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(key.getEncoded())
                + "\n-----END PUBLIC KEY-----";
    }
}
