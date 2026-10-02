package com.cryptoexchange.auth.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cryptoexchange.auth.config.JwtProperties;
import com.cryptoexchange.auth.domain.User;
import com.cryptoexchange.auth.domain.UserRole;
import com.github.f4b6a3.uuid.UuidCreator;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class JwtTokenProviderTest {

    @Test
    @DisplayName("Should generate valid RS256 access token with expected claims")
    void shouldGenerateValidRs256AccessTokenWithExpectedClaims() {
        JwtProperties properties = new JwtProperties(900, 604800, "crypto-exchange", null, null);
        JwtTokenProvider provider = new JwtTokenProvider(properties);

        UUID userId = UuidCreator.getTimeOrderedEpoch();
        User user =
                User.builder()
                        .id(userId)
                        .email("alice@example.com")
                        .username("alice")
                        .passwordHash("hashed")
                        .role(UserRole.ROLE_USER)
                        .build();

        String token = provider.generateAccessToken(user);
        assertThat(token).isNotBlank();

        Jws<Claims> jws =
                Jwts.parser().verifyWith(provider.getPublicKey()).build().parseSignedClaims(token);

        Claims claims = jws.getPayload();
        assertThat(claims.getSubject()).isEqualTo(userId.toString());
        assertThat(claims.get("role", String.class)).isEqualTo("ROLE_USER");
        assertThat(claims.getIssuer()).isEqualTo("crypto-exchange");
        assertThat(claims.get("type", String.class)).isEqualTo("ACCESS");
        assertThat(claims.getId()).isNotBlank();

        Date issuedAt = claims.getIssuedAt();
        Date expiration = claims.getExpiration();
        assertThat(issuedAt).isNotNull();
        assertThat(expiration).isNotNull();
        long diffSeconds = (expiration.getTime() - issuedAt.getTime()) / 1000;
        assertThat(diffSeconds).isEqualTo(900);
    }

    @Test
    @DisplayName("Should generate opaque refresh token and compute deterministic SHA-256 hash")
    void shouldGenerateOpaqueRefreshTokenAndHash() {
        JwtProperties properties = new JwtProperties(900, 604800, "crypto-exchange", null, null);
        JwtTokenProvider provider = new JwtTokenProvider(properties);

        String refreshToken1 = provider.generateRefreshToken();
        String refreshToken2 = provider.generateRefreshToken();

        assertThat(refreshToken1).isNotBlank();
        assertThat(refreshToken2).isNotBlank();
        assertThat(refreshToken1).isNotEqualTo(refreshToken2);

        String hash1a = provider.hashToken(refreshToken1);
        String hash1b = provider.hashToken(refreshToken1);
        String hash2 = provider.hashToken(refreshToken2);

        assertThat(hash1a).hasSize(64);
        assertThat(hash1a).isEqualTo(hash1b);
        assertThat(hash1a).isNotEqualTo(hash2);
    }

    @Test
    @DisplayName("Should parse and initialize configured PEM keys")
    void shouldParseAndInitializeConfiguredPemKeys() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair kp = kpg.generateKeyPair();

        String privPem = formatPem("PRIVATE", kp.getPrivate().getEncoded());
        String pubPem = formatPem("PUBLIC", kp.getPublic().getEncoded());

        JwtProperties properties =
                new JwtProperties(900, 604800, "crypto-exchange", privPem, pubPem);
        JwtTokenProvider provider = new JwtTokenProvider(properties);

        UUID userId = UUID.randomUUID();
        User user =
                User.builder()
                        .id(userId)
                        .email("bob@example.com")
                        .username("bob")
                        .passwordHash("hashed")
                        .role(UserRole.ROLE_ADMIN)
                        .build();

        String token = provider.generateAccessToken(user);

        Jws<Claims> jws = Jwts.parser().verifyWith(kp.getPublic()).build().parseSignedClaims(token);

        assertThat(jws.getPayload().getSubject()).isEqualTo(userId.toString());
        assertThat(jws.getPayload().get("role", String.class)).isEqualTo("ROLE_ADMIN");
    }

    @Test
    @DisplayName("Should throw IllegalStateException when only one key of the pair is configured")
    void shouldThrowIllegalStateExceptionWhenOnlyPrivateKeyConfigured() {
        JwtProperties properties =
                new JwtProperties(900, 604800, "crypto-exchange", "dummy-key", null);

        assertThatThrownBy(() -> new JwtTokenProvider(properties))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(
                        "Both jwt.private-key and jwt.public-key must be configured together");
    }

    @Test
    @DisplayName("Should throw IllegalStateException when configured PEM keys are malformed")
    void shouldThrowIllegalStateExceptionWhenPemKeyIsMalformed() {
        JwtProperties properties =
                new JwtProperties(
                        900,
                        604800,
                        "crypto-exchange",
                        "invalid-private-pem",
                        "invalid-public-pem");

        assertThatThrownBy(() -> new JwtTokenProvider(properties))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Failed to parse configured RSA PEM keys for JWT signing");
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
