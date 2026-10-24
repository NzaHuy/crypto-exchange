package com.cryptoexchange.auth.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cryptoexchange.auth.config.JwtProperties;
import com.cryptoexchange.auth.domain.User;
import com.cryptoexchange.auth.domain.UserRole;
import com.github.f4b6a3.uuid.UuidCreator;
import io.jsonwebtoken.Jwts;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class JwtTokenProviderValidationTest {

    private JwtTokenProvider provider;

    @BeforeEach
    void setUp() {
        JwtProperties properties = new JwtProperties(900, 604800, "crypto-exchange", null, null);
        provider = new JwtTokenProvider(properties);
    }

    @Test
    @DisplayName("Should parse and validate genuine access token with expected claims")
    void shouldParseAndValidateGenuineAccessTokenWithExpectedClaims() {
        UUID userId = UuidCreator.getTimeOrderedEpoch();
        User user =
                User.builder()
                        .id(userId)
                        .email("trader@crypto.local")
                        .username("trader_joe")
                        .passwordHash("hashed")
                        .role(UserRole.ROLE_USER)
                        .build();

        String token = provider.generateAccessToken(user);
        JwtClaims claims = provider.parseAndValidateAccessToken(token);

        assertThat(claims).isNotNull();
        assertThat(claims.userId()).isEqualTo(userId);
        assertThat(claims.role()).isEqualTo(UserRole.ROLE_USER);
        assertThat(claims.jti()).isNotBlank();
        assertThat(claims.expiresAt()).isNotNull();
    }

    @Test
    @DisplayName("Should throw ExpiredTokenException when access token has expired")
    void shouldThrowExpiredTokenExceptionWhenTokenIsExpired() {
        JwtProperties expiredProps = new JwtProperties(-10, 604800, "crypto-exchange", null, null);
        JwtTokenProvider expiredProvider = new JwtTokenProvider(expiredProps);

        User user = User.register("expired@crypto.local", "expired_user", "hashed");
        String expiredToken = expiredProvider.generateAccessToken(user);

        assertThatThrownBy(() -> expiredProvider.parseAndValidateAccessToken(expiredToken))
                .isInstanceOf(ExpiredTokenException.class)
                .hasMessageContaining("expired");
    }

    @Test
    @DisplayName("Should throw InvalidTokenException when expired token has invalid type or issuer")
    void shouldThrowInvalidTokenExceptionWhenExpiredTokenHasInvalidTypeOrIssuer() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair keyPair = kpg.generateKeyPair();

        String privPem = formatPem("PRIVATE", keyPair.getPrivate().getEncoded());
        String pubPem = formatPem("PUBLIC", keyPair.getPublic().getEncoded());

        JwtProperties customProps =
                new JwtProperties(900, 604800, "crypto-exchange", privPem, pubPem);
        JwtTokenProvider customProvider = new JwtTokenProvider(customProps);

        Instant now = Instant.now().minusSeconds(100);
        String expiredRefreshToken =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject(UUID.randomUUID().toString())
                        .claim("role", "ROLE_USER")
                        .claim("type", "REFRESH")
                        .issuedAt(Date.from(now.minusSeconds(900)))
                        .expiration(Date.from(now))
                        .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();

        assertThatThrownBy(() -> customProvider.parseAndValidateAccessToken(expiredRefreshToken))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Invalid token type: expected ACCESS but got REFRESH");
    }

    @Test
    @DisplayName("Should throw InvalidTokenException when expired token has non-RS256 algorithm")
    void shouldThrowInvalidTokenExceptionWhenExpiredTokenHasNonRS256Algorithm() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair keyPair = kpg.generateKeyPair();

        String privPem = formatPem("PRIVATE", keyPair.getPrivate().getEncoded());
        String pubPem = formatPem("PUBLIC", keyPair.getPublic().getEncoded());

        JwtProperties customProps =
                new JwtProperties(900, 604800, "crypto-exchange", privPem, pubPem);
        JwtTokenProvider customProvider = new JwtTokenProvider(customProps);

        Instant now = Instant.now().minusSeconds(100);
        String expiredRS384Token =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject(UUID.randomUUID().toString())
                        .claim("role", "ROLE_USER")
                        .claim("type", "ACCESS")
                        .issuedAt(Date.from(now.minusSeconds(900)))
                        .expiration(Date.from(now))
                        .signWith(keyPair.getPrivate(), Jwts.SIG.RS384)
                        .compact();

        assertThatThrownBy(() -> customProvider.parseAndValidateAccessToken(expiredRS384Token))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Unsupported algorithm: expected RS256 but got RS384");
    }

    @Test
    @DisplayName("Should throw InvalidTokenException when token payload has been tampered")
    void shouldThrowInvalidTokenExceptionWhenPayloadIsTampered() {
        User user = User.register("alice@crypto.local", "alice", "hashed");
        String genuineToken = provider.generateAccessToken(user);

        String[] parts = genuineToken.split("\\.");
        assertThat(parts).hasSize(3);

        String decodedPayload =
                new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        String tamperedPayload =
                decodedPayload.replace("\"role\":\"ROLE_USER\"", "\"role\":\"ROLE_ADMIN\"");
        String tamperedToken =
                parts[0]
                        + "."
                        + Base64.getUrlEncoder()
                                .withoutPadding()
                                .encodeToString(tamperedPayload.getBytes(StandardCharsets.UTF_8))
                        + "."
                        + parts[2];

        assertThatThrownBy(() -> provider.parseAndValidateAccessToken(tamperedToken))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Invalid JWT signature or structure");
    }

    @Test
    @DisplayName("Should throw InvalidTokenException when token is signed by rogue RSA key")
    void shouldThrowInvalidTokenExceptionWhenSignedWithRogueKey() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair roguePair = kpg.generateKeyPair();

        Instant now = Instant.now();
        String forgedToken =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject(UUID.randomUUID().toString())
                        .claim("role", "ROLE_USER")
                        .claim("type", "ACCESS")
                        .id(UUID.randomUUID().toString())
                        .issuedAt(Date.from(now))
                        .expiration(Date.from(now.plusSeconds(900)))
                        .signWith(roguePair.getPrivate(), Jwts.SIG.RS256)
                        .compact();

        assertThatThrownBy(() -> provider.parseAndValidateAccessToken(forgedToken))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Invalid JWT signature or structure");
    }

    @Test
    @DisplayName("Should throw InvalidTokenException when issuer does not match configuration")
    void shouldThrowInvalidTokenExceptionWhenIssuerMismatch() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair keyPair = kpg.generateKeyPair();

        String privPem = formatPem("PRIVATE", keyPair.getPrivate().getEncoded());
        String pubPem = formatPem("PUBLIC", keyPair.getPublic().getEncoded());

        JwtProperties customProps =
                new JwtProperties(900, 604800, "crypto-exchange", privPem, pubPem);
        JwtTokenProvider customProvider = new JwtTokenProvider(customProps);

        Instant now = Instant.now();
        String rogueIssuerToken =
                Jwts.builder()
                        .issuer("malicious-exchange")
                        .subject(UUID.randomUUID().toString())
                        .claim("role", "ROLE_USER")
                        .claim("type", "ACCESS")
                        .id(UUID.randomUUID().toString())
                        .issuedAt(Date.from(now))
                        .expiration(Date.from(now.plusSeconds(900)))
                        .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();

        assertThatThrownBy(() -> customProvider.parseAndValidateAccessToken(rogueIssuerToken))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Issuer mismatch");
    }

    @Test
    @DisplayName("Should throw InvalidTokenException when claim type is not ACCESS")
    void shouldThrowInvalidTokenExceptionWhenTypeIsNotAccess() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair keyPair = kpg.generateKeyPair();

        String privPem = formatPem("PRIVATE", keyPair.getPrivate().getEncoded());
        String pubPem = formatPem("PUBLIC", keyPair.getPublic().getEncoded());

        JwtProperties customProps =
                new JwtProperties(900, 604800, "crypto-exchange", privPem, pubPem);
        JwtTokenProvider customProvider = new JwtTokenProvider(customProps);

        Instant now = Instant.now();
        String refreshAsAccessToken =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject(UUID.randomUUID().toString())
                        .claim("role", "ROLE_USER")
                        .claim("type", "REFRESH")
                        .id(UUID.randomUUID().toString())
                        .issuedAt(Date.from(now))
                        .expiration(Date.from(now.plusSeconds(900)))
                        .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();

        assertThatThrownBy(() -> customProvider.parseAndValidateAccessToken(refreshAsAccessToken))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Invalid token type");
    }

    @Test
    @DisplayName("Should throw InvalidTokenException when subject is not a valid UUID")
    void shouldThrowInvalidTokenExceptionWhenSubjectIsNotUuid() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair keyPair = kpg.generateKeyPair();

        String privPem = formatPem("PRIVATE", keyPair.getPrivate().getEncoded());
        String pubPem = formatPem("PUBLIC", keyPair.getPublic().getEncoded());

        JwtProperties customProps =
                new JwtProperties(900, 604800, "crypto-exchange", privPem, pubPem);
        JwtTokenProvider customProvider = new JwtTokenProvider(customProps);

        Instant now = Instant.now();
        String nonUuidSubToken =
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

        assertThatThrownBy(() -> customProvider.parseAndValidateAccessToken(nonUuidSubToken))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Invalid user ID in subject claim");
    }

    @Test
    @DisplayName("Should throw InvalidTokenException when role claim is invalid or unknown")
    void shouldThrowInvalidTokenExceptionWhenRoleIsInvalid() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair keyPair = kpg.generateKeyPair();

        String privPem = formatPem("PRIVATE", keyPair.getPrivate().getEncoded());
        String pubPem = formatPem("PUBLIC", keyPair.getPublic().getEncoded());

        JwtProperties customProps =
                new JwtProperties(900, 604800, "crypto-exchange", privPem, pubPem);
        JwtTokenProvider customProvider = new JwtTokenProvider(customProps);

        Instant now = Instant.now();
        String invalidRoleToken =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject(UUID.randomUUID().toString())
                        .claim("role", "ROLE_SUPERUSER")
                        .claim("type", "ACCESS")
                        .id(UUID.randomUUID().toString())
                        .issuedAt(Date.from(now))
                        .expiration(Date.from(now.plusSeconds(900)))
                        .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();

        assertThatThrownBy(() -> customProvider.parseAndValidateAccessToken(invalidRoleToken))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Invalid role claim");
    }

    @Test
    @DisplayName("Should throw InvalidTokenException when expiration claim is missing")
    void shouldThrowInvalidTokenExceptionWhenExpirationIsMissing() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair keyPair = kpg.generateKeyPair();

        String privPem = formatPem("PRIVATE", keyPair.getPrivate().getEncoded());
        String pubPem = formatPem("PUBLIC", keyPair.getPublic().getEncoded());

        JwtProperties customProps =
                new JwtProperties(900, 604800, "crypto-exchange", privPem, pubPem);
        JwtTokenProvider customProvider = new JwtTokenProvider(customProps);

        Instant now = Instant.now();
        String tokenWithoutExp =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject(UUID.randomUUID().toString())
                        .claim("role", "ROLE_USER")
                        .claim("type", "ACCESS")
                        .id(UUID.randomUUID().toString())
                        .issuedAt(Date.from(now))
                        .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();

        assertThatThrownBy(() -> customProvider.parseAndValidateAccessToken(tokenWithoutExp))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Missing expiration claim in access token");
    }

    @Test
    @DisplayName("Should parse and validate token when jti claim is missing")
    void shouldParseAndValidateTokenWhenJtiIsMissing() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair keyPair = kpg.generateKeyPair();

        String privPem = formatPem("PRIVATE", keyPair.getPrivate().getEncoded());
        String pubPem = formatPem("PUBLIC", keyPair.getPublic().getEncoded());

        JwtProperties customProps =
                new JwtProperties(900, 604800, "crypto-exchange", privPem, pubPem);
        JwtTokenProvider customProvider = new JwtTokenProvider(customProps);

        Instant now = Instant.now();
        UUID userId = UUID.randomUUID();
        String tokenWithoutJti =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject(userId.toString())
                        .claim("role", "ROLE_USER")
                        .claim("type", "ACCESS")
                        .issuedAt(Date.from(now))
                        .expiration(Date.from(now.plusSeconds(900)))
                        .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();

        JwtClaims claims = customProvider.parseAndValidateAccessToken(tokenWithoutJti);
        assertThat(claims).isNotNull();
        assertThat(claims.userId()).isEqualTo(userId);
        assertThat(claims.role()).isEqualTo(UserRole.ROLE_USER);
        assertThat(claims.jti()).isNull();
    }

    @Test
    @DisplayName("Should throw InvalidTokenException when algorithm is not RS256")
    void shouldThrowInvalidTokenExceptionWhenAlgorithmIsNotRS256() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair keyPair = kpg.generateKeyPair();

        String privPem = formatPem("PRIVATE", keyPair.getPrivate().getEncoded());
        String pubPem = formatPem("PUBLIC", keyPair.getPublic().getEncoded());

        JwtProperties customProps =
                new JwtProperties(900, 604800, "crypto-exchange", privPem, pubPem);
        JwtTokenProvider customProvider = new JwtTokenProvider(customProps);

        Instant now = Instant.now();
        String tokenWithRS384 =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject(UUID.randomUUID().toString())
                        .claim("role", "ROLE_USER")
                        .claim("type", "ACCESS")
                        .id(UUID.randomUUID().toString())
                        .issuedAt(Date.from(now))
                        .expiration(Date.from(now.plusSeconds(900)))
                        .signWith(keyPair.getPrivate(), Jwts.SIG.RS384)
                        .compact();

        assertThatThrownBy(() -> customProvider.parseAndValidateAccessToken(tokenWithRS384))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Unsupported algorithm: expected RS256");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "not-a-jwt", "abc.def", "abc.def.ghi.extra"})
    @DisplayName("Should throw InvalidTokenException when token is null, empty, or malformed")
    void shouldThrowInvalidTokenExceptionWhenTokenIsMalformedOrEmpty(String malformedToken) {
        assertThatThrownBy(() -> provider.parseAndValidateAccessToken(malformedToken))
                .isInstanceOf(InvalidTokenException.class);
    }

    private static String formatPem(String type, byte[] keyBytes) {
        String marker = "-----";
        return marker
                + "BEGIN "
                + type
                + " KEY"
                + marker
                + "\n"
                + Base64.getMimeEncoder().encodeToString(keyBytes)
                + "\n"
                + marker
                + "END "
                + type
                + " KEY"
                + marker;
    }
}
