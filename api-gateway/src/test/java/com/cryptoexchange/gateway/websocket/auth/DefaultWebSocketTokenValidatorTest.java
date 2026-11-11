package com.cryptoexchange.gateway.websocket.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cryptoexchange.gateway.security.GatewayJwtValidator;
import com.cryptoexchange.gateway.security.TestJwtKeyUtils;
import com.cryptoexchange.gateway.websocket.config.GatewayJwtProperties;
import io.jsonwebtoken.Jwts;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DefaultWebSocketTokenValidatorTest {

    private static KeyPair keyPair;
    private static String validPemPublicKey;

    @BeforeAll
    static void generateKeys() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        keyPair = kpg.generateKeyPair();
        validPemPublicKey = TestJwtKeyUtils.toPem(keyPair.getPublic());
    }

    private DefaultWebSocketTokenValidator createValidator(GatewayJwtProperties properties) {
        return new DefaultWebSocketTokenValidator(new GatewayJwtValidator(properties));
    }

    private String createToken(
            String sub,
            String role,
            String type,
            String issuer,
            Instant issuedAt,
            Instant expiresAt) {
        var builder =
                Jwts.builder()
                        .issuer(issuer)
                        .claim("type", type)
                        .issuedAt(Date.from(issuedAt))
                        .expiration(Date.from(expiresAt))
                        .signWith(keyPair.getPrivate(), Jwts.SIG.RS256);
        if (sub != null) {
            builder.subject(sub);
        }
        if (role != null) {
            builder.claim("role", role);
        }
        return builder.compact();
    }

    @Test
    @DisplayName("Should extract userId from valid RS256 JWT")
    void shouldExtractUserIdFromValidToken() {
        GatewayJwtProperties properties =
                new GatewayJwtProperties(validPemPublicKey, "crypto-exchange");
        DefaultWebSocketTokenValidator validator = createValidator(properties);

        Instant now = Instant.now();
        String userId = UUID.randomUUID().toString();
        String token =
                createToken(
                        userId,
                        "ROLE_USER",
                        "ACCESS",
                        "crypto-exchange",
                        now,
                        now.plusSeconds(900));

        Optional<String> result = validator.validateAndExtractUserId(token);
        assertThat(result).isPresent().contains(userId);
    }

    @Test
    @DisplayName("Should return empty for null or blank token")
    void shouldReturnEmptyForNullOrBlankToken() {
        GatewayJwtProperties properties =
                new GatewayJwtProperties(validPemPublicKey, "crypto-exchange");
        DefaultWebSocketTokenValidator validator = createValidator(properties);

        assertThat(validator.validateAndExtractUserId(null)).isEmpty();
        assertThat(validator.validateAndExtractUserId("   ")).isEmpty();
    }

    @Test
    @DisplayName("Should return empty when token type claim is not ACCESS")
    void shouldRejectNonAccessTokenType() {
        GatewayJwtProperties properties =
                new GatewayJwtProperties(validPemPublicKey, "crypto-exchange");
        DefaultWebSocketTokenValidator validator = createValidator(properties);

        Instant now = Instant.now();
        String token =
                createToken(
                        UUID.randomUUID().toString(),
                        "ROLE_USER",
                        "REFRESH",
                        "crypto-exchange",
                        now,
                        now.plusSeconds(900));

        assertThat(validator.validateAndExtractUserId(token)).isEmpty();
    }

    @Test
    @DisplayName("Should return empty when subject claim is missing or blank")
    void shouldRejectMissingSubject() {
        GatewayJwtProperties properties =
                new GatewayJwtProperties(validPemPublicKey, "crypto-exchange");
        DefaultWebSocketTokenValidator validator = createValidator(properties);

        Instant now = Instant.now();
        String token =
                createToken(
                        null, "ROLE_USER", "ACCESS", "crypto-exchange", now, now.plusSeconds(900));

        assertThat(validator.validateAndExtractUserId(token)).isEmpty();
    }

    @Test
    @DisplayName("Should return empty when subject claim is not a valid UUID")
    void shouldRejectNonUuidSubject() {
        GatewayJwtProperties properties =
                new GatewayJwtProperties(validPemPublicKey, "crypto-exchange");
        DefaultWebSocketTokenValidator validator = createValidator(properties);

        Instant now = Instant.now();
        String token =
                createToken(
                        "invalid-subject",
                        "ROLE_USER",
                        "ACCESS",
                        "crypto-exchange",
                        now,
                        now.plusSeconds(900));

        assertThat(validator.validateAndExtractUserId(token)).isEmpty();
    }

    @Test
    @DisplayName("Should return empty when role claim is missing")
    void shouldRejectMissingRole() {
        GatewayJwtProperties properties =
                new GatewayJwtProperties(validPemPublicKey, "crypto-exchange");
        DefaultWebSocketTokenValidator validator = createValidator(properties);

        Instant now = Instant.now();
        String token =
                createToken(
                        UUID.randomUUID().toString(),
                        null,
                        "ACCESS",
                        "crypto-exchange",
                        now,
                        now.plusSeconds(900));

        assertThat(validator.validateAndExtractUserId(token)).isEmpty();
    }

    @Test
    @DisplayName("Should return empty when issuer is unexpected")
    void shouldRejectWrongIssuer() {
        GatewayJwtProperties properties =
                new GatewayJwtProperties(validPemPublicKey, "crypto-exchange");
        DefaultWebSocketTokenValidator validator = createValidator(properties);

        Instant now = Instant.now();
        String token =
                createToken(
                        UUID.randomUUID().toString(),
                        "ROLE_USER",
                        "ACCESS",
                        "wrong-issuer",
                        now,
                        now.plusSeconds(900));

        assertThat(validator.validateAndExtractUserId(token)).isEmpty();
    }

    @Test
    @DisplayName("Should return empty when token is expired")
    void shouldRejectExpiredToken() {
        GatewayJwtProperties properties =
                new GatewayJwtProperties(validPemPublicKey, "crypto-exchange");
        DefaultWebSocketTokenValidator validator = createValidator(properties);

        Instant now = Instant.now();
        String token =
                createToken(
                        UUID.randomUUID().toString(),
                        "ROLE_USER",
                        "ACCESS",
                        "crypto-exchange",
                        now.minusSeconds(1800),
                        now.minusSeconds(900));

        assertThat(validator.validateAndExtractUserId(token)).isEmpty();
    }

    @Test
    @DisplayName("Should return empty when signature is invalid or forged")
    void shouldRejectForgedSignature() throws Exception {
        GatewayJwtProperties properties =
                new GatewayJwtProperties(validPemPublicKey, "crypto-exchange");
        DefaultWebSocketTokenValidator validator = createValidator(properties);

        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair untrustedPair = kpg.generateKeyPair();

        Instant now = Instant.now();
        String forgedToken =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject(UUID.randomUUID().toString())
                        .claim("role", "ROLE_USER")
                        .claim("type", "ACCESS")
                        .issuedAt(Date.from(now))
                        .expiration(Date.from(now.plusSeconds(900)))
                        .signWith(untrustedPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();

        assertThat(validator.validateAndExtractUserId(forgedToken)).isEmpty();
    }

    @Test
    @DisplayName("Should throw IllegalStateException when public key properties are null or blank")
    void shouldThrowWhenNoKeyConfigured() {
        assertThatThrownBy(() -> createValidator(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("RSA public key must be configured");

        GatewayJwtProperties blankKeyProps = new GatewayJwtProperties("   ", null);
        assertThatThrownBy(() -> createValidator(blankKeyProps))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("RSA public key must be configured");
    }

    @Test
    @DisplayName("Should throw IllegalStateException when configured PEM is malformed")
    void shouldThrowWhenPemKeyIsMalformed() {
        GatewayJwtProperties malformedProps =
                new GatewayJwtProperties("INVALID_PEM_DATA", "crypto-exchange");
        assertThatThrownBy(() -> createValidator(malformedProps))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Failed to parse configured RSA public key");
    }
}
