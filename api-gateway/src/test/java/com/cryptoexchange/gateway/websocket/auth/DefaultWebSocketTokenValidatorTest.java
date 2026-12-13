package com.cryptoexchange.gateway.websocket.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cryptoexchange.gateway.security.GatewayJwtValidator;
import com.cryptoexchange.gateway.websocket.config.GatewayJwtProperties;
import io.jsonwebtoken.Jwts;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Date;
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
        validPemPublicKey = toPem(keyPair.getPublic());
    }

    private static String toPem(PublicKey key) {
        return "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(key.getEncoded())
                + "\n-----END PUBLIC KEY-----";
    }

    private DefaultWebSocketTokenValidator createValidator(GatewayJwtProperties properties) {
        return new DefaultWebSocketTokenValidator(new GatewayJwtValidator(properties));
    }

    private String createToken(
            String sub, String type, String issuer, Instant issuedAt, Instant expiresAt) {
        return Jwts.builder()
                .issuer(issuer)
                .subject(sub)
                .claim("type", type)
                .issuedAt(Date.from(issuedAt))
                .expiration(Date.from(expiresAt))
                .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                .compact();
    }

    @Test
    @DisplayName("Should return Valid result with userId and expiresAt from valid RS256 JWT")
    void shouldExtractUserIdFromValidToken() {
        GatewayJwtProperties properties =
                new GatewayJwtProperties(validPemPublicKey, "crypto-exchange");
        DefaultWebSocketTokenValidator validator = createValidator(properties);

        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Instant expiresAt = now.plusSeconds(900);
        String token = createToken("user-12345", "ACCESS", "crypto-exchange", now, expiresAt);

        WebSocketAuthValidationResult result = validator.validate(token);
        assertThat(result)
                .isEqualTo(new WebSocketAuthValidationResult.Valid("user-12345", expiresAt));
    }

    @Test
    @DisplayName("Should return Invalid for null or blank token")
    void shouldReturnEmptyForNullOrBlankToken() {
        GatewayJwtProperties properties =
                new GatewayJwtProperties(validPemPublicKey, "crypto-exchange");
        DefaultWebSocketTokenValidator validator = createValidator(properties);

        assertThat(validator.validate(null))
                .isInstanceOf(WebSocketAuthValidationResult.Invalid.class);
        assertThat(validator.validate("   "))
                .isInstanceOf(WebSocketAuthValidationResult.Invalid.class);
    }

    @Test
    @DisplayName("Should return Invalid when token type claim is not ACCESS")
    void shouldRejectNonAccessTokenType() {
        GatewayJwtProperties properties =
                new GatewayJwtProperties(validPemPublicKey, "crypto-exchange");
        DefaultWebSocketTokenValidator validator = createValidator(properties);

        Instant now = Instant.now();
        String token =
                createToken("user-12345", "REFRESH", "crypto-exchange", now, now.plusSeconds(900));

        assertThat(validator.validate(token))
                .isInstanceOf(WebSocketAuthValidationResult.Invalid.class);
    }

    @Test
    @DisplayName("Should return Invalid when subject claim is missing or blank")
    void shouldRejectMissingSubject() {
        GatewayJwtProperties properties =
                new GatewayJwtProperties(validPemPublicKey, "crypto-exchange");
        DefaultWebSocketTokenValidator validator = createValidator(properties);

        Instant now = Instant.now();
        String token = createToken(null, "ACCESS", "crypto-exchange", now, now.plusSeconds(900));

        assertThat(validator.validate(token))
                .isInstanceOf(WebSocketAuthValidationResult.Invalid.class);
    }

    @Test
    @DisplayName("Should return Invalid when issuer is unexpected")
    void shouldRejectWrongIssuer() {
        GatewayJwtProperties properties =
                new GatewayJwtProperties(validPemPublicKey, "crypto-exchange");
        DefaultWebSocketTokenValidator validator = createValidator(properties);

        Instant now = Instant.now();
        String token =
                createToken("user-12345", "ACCESS", "wrong-issuer", now, now.plusSeconds(900));

        assertThat(validator.validate(token))
                .isInstanceOf(WebSocketAuthValidationResult.Invalid.class);
    }

    @Test
    @DisplayName("Should return Expired when token is expired")
    void shouldRejectExpiredToken() {
        GatewayJwtProperties properties =
                new GatewayJwtProperties(validPemPublicKey, "crypto-exchange");
        DefaultWebSocketTokenValidator validator = createValidator(properties);

        Instant now = Instant.now();
        String token =
                createToken(
                        "user-12345",
                        "ACCESS",
                        "crypto-exchange",
                        now.minusSeconds(1800),
                        now.minusSeconds(900));

        assertThat(validator.validate(token))
                .isInstanceOf(WebSocketAuthValidationResult.Expired.class);
    }

    @Test
    @DisplayName("Should return Invalid when signature is invalid or forged")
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
                        .subject("user-12345")
                        .claim("type", "ACCESS")
                        .issuedAt(Date.from(now))
                        .expiration(Date.from(now.plusSeconds(900)))
                        .signWith(untrustedPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();

        assertThat(validator.validate(forgedToken))
                .isInstanceOf(WebSocketAuthValidationResult.Invalid.class);
    }

    @Test
    @DisplayName("Should return Invalid when expiration claim is missing")
    void shouldRejectMissingExpirationClaim() {
        GatewayJwtProperties properties =
                new GatewayJwtProperties(validPemPublicKey, "crypto-exchange");
        DefaultWebSocketTokenValidator validator = createValidator(properties);

        Instant now = Instant.now();
        String tokenWithoutExp =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject("user-12345")
                        .claim("type", "ACCESS")
                        .issuedAt(Date.from(now))
                        .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();

        assertThat(validator.validate(tokenWithoutExp))
                .isInstanceOf(WebSocketAuthValidationResult.Invalid.class);
    }

    @Test
    @DisplayName("Should generate ephemeral RSA key when properties are null or key is blank")
    void shouldGenerateEphemeralKeyWhenNoKeyConfigured() {
        DefaultWebSocketTokenValidator validatorNullProps = createValidator(null);
        assertThat(validatorNullProps).isNotNull();

        GatewayJwtProperties blankKeyProps = new GatewayJwtProperties("", null);
        DefaultWebSocketTokenValidator validatorBlankKey = createValidator(blankKeyProps);
        assertThat(validatorBlankKey).isNotNull();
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
