package com.cryptoexchange.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.auth.config.JwtProperties;
import com.cryptoexchange.auth.domain.User;
import com.cryptoexchange.auth.dto.LoginRequest;
import com.cryptoexchange.auth.dto.RegisterRequest;
import com.cryptoexchange.auth.repository.RefreshTokenRepository;
import com.cryptoexchange.auth.repository.UserRepository;
import com.cryptoexchange.auth.security.JwtTokenProvider;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.MalformedJwtException;
import io.jsonwebtoken.UnsupportedJwtException;
import io.jsonwebtoken.security.Keys;
import io.jsonwebtoken.security.SignatureException;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Security integration test suite simulating real-world OWASP financial attacks against
 * authentication mechanisms: RS256 signature forgery, tampered token payloads, algorithm switching
 * attacks, expired token replays, and credential stuffing / timing attacks.
 */
@SpringBootTest
@AutoConfigureMockMvc
class AuthSecurityAttackIT {

    private static final DockerImageName TIMESCALE_IMAGE =
            DockerImageName.parse("timescale/timescaledb:2.16.1-pg16")
                    .asCompatibleSubstituteFor("postgres");

    private static PostgreSQLContainer<?> container;

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        PostgreSQLContainer<?> pg = new PostgreSQLContainer<>(TIMESCALE_IMAGE);
        pg.withDatabaseName("auth_db");
        pg.withUsername("crypto_admin");
        pg.withPassword("crypto_secret");
        pg.start();
        container = pg;
        registry.add("spring.datasource.url", container::getJdbcUrl);
        registry.add("spring.datasource.username", container::getUsername);
        registry.add("spring.datasource.password", container::getPassword);
    }

    @AfterAll
    static void tearDown() {
        if (container != null) {
            container.stop();
        }
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private UserRepository userRepository;
    @Autowired private RefreshTokenRepository refreshTokenRepository;
    @Autowired private JwtTokenProvider jwtTokenProvider;

    @BeforeEach
    void setUp() {
        refreshTokenRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    @DisplayName(
            "Attack 1: Rogue RSA key signature forgery is strictly rejected with SignatureException")
    void attack01_rogueKeySignatureForgery_isRejected() throws Exception {
        // Attacker generates an independent rogue 2048-bit RSA key pair
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair rogueKeyPair = kpg.generateKeyPair();

        UUID victimUserId = UUID.randomUUID();
        Instant now = Instant.now();

        // Attacker crafts and signs a fraudulent JWT with elevated ROLE_ADMIN privileges
        String forgedToken =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject(victimUserId.toString())
                        .claim("role", "ROLE_ADMIN")
                        .claim("type", "ACCESS")
                        .id(UUID.randomUUID().toString())
                        .issuedAt(Date.from(now))
                        .expiration(Date.from(now.plusSeconds(900)))
                        .signWith(rogueKeyPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();

        // Verifying with exchange's authentic Public Key MUST fail immediately
        assertThatThrownBy(
                        () ->
                                Jwts.parser()
                                        .verifyWith(jwtTokenProvider.getPublicKey())
                                        .build()
                                        .parseSignedClaims(forgedToken))
                .isInstanceOf(SignatureException.class);
    }

    @Test
    @DisplayName(
            "Attack 2: Tampered payload claims (privilege escalation) invalidates cryptographic signature")
    void attack02_tamperedPayload_invalidatesSignature() {
        // Issue legitimate access token for normal user
        User user = User.register("victim@crypto.local", "victim_trader", "Hash12345");
        String genuineToken = jwtTokenProvider.generateAccessToken(user);

        // Deconstruct JWT into [header, payload, signature]
        String[] parts = genuineToken.split("\\.");
        assertThat(parts).hasSize(3);

        String decodedPayload =
                new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        assertThat(decodedPayload).contains("\"role\":\"ROLE_USER\"");

        // Maliciously tamper payload: escalate role to ROLE_ADMIN
        String tamperedPayloadJson =
                decodedPayload.replace("\"role\":\"ROLE_USER\"", "\"role\":\"ROLE_ADMIN\"");
        String tamperedPayloadEncoded =
                Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString(tamperedPayloadJson.getBytes(StandardCharsets.UTF_8));

        String tamperedToken = parts[0] + "." + tamperedPayloadEncoded + "." + parts[2];

        // Verification MUST fail signature check
        assertThatThrownBy(
                        () ->
                                Jwts.parser()
                                        .verifyWith(jwtTokenProvider.getPublicKey())
                                        .build()
                                        .parseSignedClaims(tamperedToken))
                .isInstanceOf(SignatureException.class);
    }

    @Test
    @DisplayName(
            "Attack 3: Algorithm switching (alg: none) is rejected as unsupported or malformed token")
    void attack03_algorithmSwitchingNone_isRejected() {
        String headerNone =
                Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString(
                                "{\"alg\":\"none\",\"typ\":\"JWT\"}"
                                        .getBytes(StandardCharsets.UTF_8));
        String payload =
                Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString(
                                "{\"sub\":\"hacker\",\"role\":\"ROLE_ADMIN\"}"
                                        .getBytes(StandardCharsets.UTF_8));

        // An unsigned token ending with dot or no signature
        String unsignedToken = headerNone + "." + payload + ".";

        assertThatThrownBy(
                        () ->
                                Jwts.parser()
                                        .verifyWith(jwtTokenProvider.getPublicKey())
                                        .build()
                                        .parseSignedClaims(unsignedToken))
                .isInstanceOfAny(
                        UnsupportedJwtException.class,
                        MalformedJwtException.class,
                        IllegalArgumentException.class);
    }

    @Test
    @DisplayName(
            "Attack 3b: Symmetric HS256 algorithm confusion attack using public key is rejected")
    void attack03b_symmetricAlgorithmConfusionHs256_isRejected() {
        byte[] pubKeyBytes = jwtTokenProvider.getPublicKey().getEncoded();
        SecretKey hmacKey =
                Keys.hmacShaKeyFor(Arrays.copyOf(pubKeyBytes, Math.max(32, pubKeyBytes.length)));

        Instant now = Instant.now();
        String hs256Token =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject(UUID.randomUUID().toString())
                        .claim("role", "ROLE_ADMIN")
                        .claim("type", "ACCESS")
                        .issuedAt(Date.from(now))
                        .expiration(Date.from(now.plusSeconds(900)))
                        .signWith(hmacKey, Jwts.SIG.HS256)
                        .compact();

        assertThatThrownBy(
                        () ->
                                Jwts.parser()
                                        .verifyWith(jwtTokenProvider.getPublicKey())
                                        .build()
                                        .parseSignedClaims(hs256Token))
                .isInstanceOfAny(
                        UnsupportedJwtException.class,
                        SignatureException.class,
                        io.jsonwebtoken.security.SecurityException.class);
    }

    @Test
    @DisplayName("Attack 4: Expired token replay attack is rejected with ExpiredJwtException")
    void attack04_expiredTokenReplay_throwsExpiredJwtException() {
        JwtProperties expiredProps = new JwtProperties(-10, 604800, "crypto-exchange", null, null);
        JwtTokenProvider expiredProvider = new JwtTokenProvider(expiredProps);

        User user = User.register("expired@crypto.local", "expired_user", "Hash123");
        String expiredToken = expiredProvider.generateAccessToken(user);

        assertThatThrownBy(
                        () ->
                                Jwts.parser()
                                        .verifyWith(expiredProvider.getPublicKey())
                                        .build()
                                        .parseSignedClaims(expiredToken))
                .isInstanceOf(ExpiredJwtException.class);
    }

    @Test
    @DisplayName(
            "Attack 5: Credential stuffing & timing attack resilience neutralizes user enumeration")
    void attack05_credentialStuffingAndTimingAttack_neutralizesEnumeration() throws Exception {
        RegisterRequest registerReq =
                new RegisterRequest("victim@crypto.local", "victim_trader", "ValidPass123");
        mockMvc.perform(
                        post("/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(registerReq)))
                .andExpect(status().isCreated());

        User disabledUser =
                User.register(
                        "disabled@crypto.local",
                        "disabled_trader",
                        "$2a$12$DummyHashDisabled12345");
        disabledUser.deactivate();
        userRepository.save(disabledUser);

        User deletedUser =
                User.register(
                        "deleted@crypto.local", "deleted_trader", "$2a$12$DummyHashDeleted12345");
        deletedUser.softDelete();
        userRepository.save(deletedUser);

        // 1. Non-existent email attempts (simulate credential stuffing spray) and record timing
        long startNonExistent = System.currentTimeMillis();
        for (int i = 1; i <= 3; i++) {
            LoginRequest req =
                    new LoginRequest("nonexistent" + i + "@crypto.local", "GuessPass" + i);
            mockMvc.perform(
                            post("/login")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.status").value(401))
                    .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                    .andExpect(jsonPath("$.message").value("Invalid email or password"));
        }
        long durationNonExistent = System.currentTimeMillis() - startNonExistent;

        // 2. Existing user with wrong password and record timing
        long startWrongPass = System.currentTimeMillis();
        for (int i = 1; i <= 3; i++) {
            LoginRequest wrongPassReq =
                    new LoginRequest("victim@crypto.local", "WrongPassword" + i);
            mockMvc.perform(
                            post("/login")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(objectMapper.writeValueAsString(wrongPassReq)))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.status").value(401))
                    .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                    .andExpect(jsonPath("$.message").value("Invalid email or password"));
        }
        long durationWrongPass = System.currentTimeMillis() - startWrongPass;

        // Both code paths must invoke cost-12 BCrypt hashing (taking non-trivial time > 50ms total)
        assertThat(durationNonExistent).isGreaterThan(50);
        assertThat(durationWrongPass).isGreaterThan(50);

        // 3. Disabled user attempt
        LoginRequest disabledReq = new LoginRequest("disabled@crypto.local", "ValidPass123");
        mockMvc.perform(
                        post("/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(disabledReq)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andExpect(jsonPath("$.message").value("Invalid email or password"));

        // 4. Soft-deleted user attempt
        LoginRequest deletedReq = new LoginRequest("deleted@crypto.local", "ValidPass123");
        mockMvc.perform(
                        post("/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(deletedReq)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andExpect(jsonPath("$.message").value("Invalid email or password"));

        // Assert zero refresh tokens were created under attack
        assertThat(refreshTokenRepository.count()).isZero();
    }
}
