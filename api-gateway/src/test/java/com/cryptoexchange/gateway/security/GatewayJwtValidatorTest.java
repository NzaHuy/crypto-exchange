package com.cryptoexchange.gateway.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cryptoexchange.gateway.security.exception.ExpiredTokenException;
import com.cryptoexchange.gateway.security.exception.InvalidTokenException;
import com.cryptoexchange.gateway.websocket.config.GatewayJwtProperties;
import io.jsonwebtoken.Jwts;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class GatewayJwtValidatorTest {

    private static KeyPair keyPair;
    private static KeyPair evilKeyPair;
    private static String publicKeyPem;

    private GatewayJwtValidator validator;

    @BeforeAll
    static void generateKeys() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        keyPair = kpg.generateKeyPair();
        evilKeyPair = kpg.generateKeyPair();
        publicKeyPem = TestJwtKeyUtils.toPem(keyPair.getPublic());
    }

    @BeforeEach
    void setUp() {
        GatewayJwtProperties properties = new GatewayJwtProperties(publicKeyPem, "crypto-exchange");
        validator = new GatewayJwtValidator(properties);
    }

    @Test
    @DisplayName("Should successfully validate RS256 token and extract userId UUID and role")
    void shouldParseAndValidateValidAccessToken() {
        UUID expectedUserId = UUID.randomUUID();
        String role = "ROLE_ADMIN";
        Instant now = Instant.now();

        String token =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject(expectedUserId.toString())
                        .claim("role", role)
                        .claim("type", "ACCESS")
                        .id(UUID.randomUUID().toString())
                        .issuedAt(Date.from(now))
                        .expiration(Date.from(now.plusSeconds(900)))
                        .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();

        GatewayJwtClaims claims = validator.parseAndValidateAccessToken(token);

        assertThat(claims).isNotNull();
        assertThat(claims.userId()).isEqualTo(expectedUserId);
        assertThat(claims.role()).isEqualTo(role);
    }

    @Test
    @DisplayName("Should reject token when role claim is absent")
    void shouldRejectTokenWhenRoleClaimAbsent() {
        String userId = UUID.randomUUID().toString();
        Instant now = Instant.now();

        String token =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject(userId)
                        .claim("type", "ACCESS")
                        .id(UUID.randomUUID().toString())
                        .issuedAt(Date.from(now))
                        .expiration(Date.from(now.plusSeconds(900)))
                        .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();

        assertThatThrownBy(() -> validator.parseAndValidateAccessToken(token))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("role");
    }

    @Test
    @DisplayName("Should reject token when subject is not a valid UUID")
    void shouldRejectNonUuidSubject() {
        Instant now = Instant.now();

        String token =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject("not-a-valid-uuid")
                        .claim("role", "ROLE_USER")
                        .claim("type", "ACCESS")
                        .id(UUID.randomUUID().toString())
                        .issuedAt(Date.from(now))
                        .expiration(Date.from(now.plusSeconds(900)))
                        .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();

        assertThatThrownBy(() -> validator.parseAndValidateAccessToken(token))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("UUID");
    }

    @Test
    @DisplayName("Should reject token when expiration claim is missing")
    void shouldRejectMissingExpiration() {
        String userId = UUID.randomUUID().toString();
        Instant now = Instant.now();

        String token =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject(userId)
                        .claim("role", "ROLE_USER")
                        .claim("type", "ACCESS")
                        .id(UUID.randomUUID().toString())
                        .issuedAt(Date.from(now))
                        .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();

        assertThatThrownBy(() -> validator.parseAndValidateAccessToken(token))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("expiration");
    }

    @Test
    @DisplayName("Should reject expired token with ExpiredTokenException")
    void shouldRejectExpiredToken() {
        String userId = UUID.randomUUID().toString();
        Instant now = Instant.now();

        String token =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject(userId)
                        .claim("role", "ROLE_USER")
                        .claim("type", "ACCESS")
                        .id(UUID.randomUUID().toString())
                        .issuedAt(Date.from(now.minusSeconds(3600)))
                        .expiration(Date.from(now.minusSeconds(100)))
                        .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();

        assertThatThrownBy(() -> validator.parseAndValidateAccessToken(token))
                .isInstanceOf(ExpiredTokenException.class)
                .hasMessageContaining("expired");
    }

    @Test
    @DisplayName("Should reject forged token signed with unknown private key")
    void shouldRejectForgedToken() {
        String userId = UUID.randomUUID().toString();
        Instant now = Instant.now();

        String token =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject(userId)
                        .claim("role", "ROLE_USER")
                        .claim("type", "ACCESS")
                        .id(UUID.randomUUID().toString())
                        .issuedAt(Date.from(now))
                        .expiration(Date.from(now.plusSeconds(900)))
                        .signWith(evilKeyPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();

        assertThatThrownBy(() -> validator.parseAndValidateAccessToken(token))
                .isInstanceOf(InvalidTokenException.class);
    }

    @Test
    @DisplayName("Should reject token with mismatched issuer")
    void shouldRejectWrongIssuer() {
        String userId = UUID.randomUUID().toString();
        Instant now = Instant.now();

        String token =
                Jwts.builder()
                        .issuer("malicious-issuer")
                        .subject(userId)
                        .claim("role", "ROLE_USER")
                        .claim("type", "ACCESS")
                        .id(UUID.randomUUID().toString())
                        .issuedAt(Date.from(now))
                        .expiration(Date.from(now.plusSeconds(900)))
                        .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();

        assertThatThrownBy(() -> validator.parseAndValidateAccessToken(token))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageFindingMatch("(?i)issuer");
    }

    @Test
    @DisplayName("Should reject non-ACCESS token type (e.g. REFRESH)")
    void shouldRejectNonAccessTokenType() {
        String userId = UUID.randomUUID().toString();
        Instant now = Instant.now();

        String token =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject(userId)
                        .claim("role", "ROLE_USER")
                        .claim("type", "REFRESH")
                        .id(UUID.randomUUID().toString())
                        .issuedAt(Date.from(now))
                        .expiration(Date.from(now.plusSeconds(900)))
                        .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();

        assertThatThrownBy(() -> validator.parseAndValidateAccessToken(token))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("type");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    @DisplayName("Should reject token with missing or blank subject claim")
    void shouldRejectMissingOrBlankSubject(String invalidSubject) {
        Instant now = Instant.now();

        var builder =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .claim("type", "ACCESS")
                        .claim("role", "ROLE_USER")
                        .id(UUID.randomUUID().toString())
                        .issuedAt(Date.from(now))
                        .expiration(Date.from(now.plusSeconds(900)));

        if (invalidSubject != null) {
            builder.subject(invalidSubject);
        }

        String token = builder.signWith(keyPair.getPrivate(), Jwts.SIG.RS256).compact();

        assertThatThrownBy(() -> validator.parseAndValidateAccessToken(token))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("subject");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    @DisplayName("Should reject null or blank token")
    void shouldRejectNullOrBlankToken(String blankToken) {
        assertThatThrownBy(() -> validator.parseAndValidateAccessToken(blankToken))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("must not be null or blank");
    }

    @Test
    @DisplayName(
            "Should throw IllegalStateException when no public key is configured or key is blank")
    void shouldThrowWhenPublicKeyUnconfigured() {
        GatewayJwtProperties nullProperties = new GatewayJwtProperties(null, "crypto-exchange");
        assertThatThrownBy(() -> new GatewayJwtValidator(nullProperties))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("RSA public key must be configured in jwt.public-key");

        GatewayJwtProperties blankProperties = new GatewayJwtProperties("   ", "crypto-exchange");
        assertThatThrownBy(() -> new GatewayJwtValidator(blankProperties))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("RSA public key must be configured in jwt.public-key");
    }
}
