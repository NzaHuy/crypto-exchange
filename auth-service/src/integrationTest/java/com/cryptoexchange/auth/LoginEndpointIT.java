package com.cryptoexchange.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.auth.domain.RefreshToken;
import com.cryptoexchange.auth.domain.User;
import com.cryptoexchange.auth.dto.LoginRequest;
import com.cryptoexchange.auth.dto.RegisterRequest;
import com.cryptoexchange.auth.repository.RefreshTokenRepository;
import com.cryptoexchange.auth.repository.UserRepository;
import com.cryptoexchange.auth.security.JwtTokenProvider;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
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
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

@SpringBootTest
@AutoConfigureMockMvc
class LoginEndpointIT {

    private static final DockerImageName TIMESCALE_IMAGE =
            DockerImageName.parse("timescale/timescaledb:2.16.1-pg16")
                    .asCompatibleSubstituteFor("postgres");

    private static PostgreSQLContainer<?> container;

    @SuppressWarnings("resource")
    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        container =
                new PostgreSQLContainer<>(TIMESCALE_IMAGE)
                        .withDatabaseName("auth_db")
                        .withUsername("crypto_admin")
                        .withPassword("crypto_secret");
        container.start();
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
    void cleanUp() {
        refreshTokenRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    @DisplayName(
            "TC-01: Full flow - Register -> Login -> Verify RS256 claims & refresh_tokens table")
    void tc01_registerAndLogin_issuesRs256AccessTokenAndHashedRefreshToken() throws Exception {
        // Step 1: Register user
        RegisterRequest registerReq =
                new RegisterRequest("alice@crypto.local", "alice_trader", "SecurePass123");
        mockMvc.perform(
                        post("/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(registerReq)))
                .andExpect(status().isCreated());

        User user = userRepository.findByEmail("alice@crypto.local").orElseThrow();
        UUID userId = user.getId();

        // Step 2: Login
        LoginRequest loginReq = new LoginRequest("alice@crypto.local", "SecurePass123");
        Instant beforeLogin = Instant.now().minus(1, ChronoUnit.SECONDS);

        MvcResult result =
                mockMvc.perform(
                                post("/login")
                                        .header("User-Agent", "Mozilla/5.0 (IntegrationTest)")
                                        .header("X-Forwarded-For", "198.51.100.25, 10.0.0.1")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(objectMapper.writeValueAsString(loginReq)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.accessToken").isString())
                        .andExpect(jsonPath("$.data.refreshToken").isString())
                        .andExpect(jsonPath("$.data.expiresIn").value(900))
                        .andReturn();

        JsonNode responseNode = objectMapper.readTree(result.getResponse().getContentAsString());
        String accessToken = responseNode.path("data").path("accessToken").asText();
        String rawRefreshToken = responseNode.path("data").path("refreshToken").asText();

        // Step 3: Validate RS256 signature and claims using Public Key
        Jws<Claims> jws =
                Jwts.parser()
                        .verifyWith(jwtTokenProvider.getPublicKey())
                        .build()
                        .parseSignedClaims(accessToken);

        Claims claims = jws.getPayload();
        assertThat(claims.getSubject()).isEqualTo(userId.toString());
        assertThat(claims.get("role", String.class)).isEqualTo("ROLE_USER");
        assertThat(claims.getIssuer()).isEqualTo("crypto-exchange");
        assertThat(claims.get("type", String.class)).isEqualTo("ACCESS");
        assertThat(claims.getId()).isNotBlank();
        long diffSeconds =
                (claims.getExpiration().getTime() - claims.getIssuedAt().getTime()) / 1000;
        assertThat(diffSeconds).isEqualTo(900);

        // Step 4: Verify Database State (User Audit Metadata)
        User refreshedUser = userRepository.findById(userId).orElseThrow();
        assertThat(refreshedUser.getLastLoginAt()).isAfterOrEqualTo(beforeLogin);
        assertThat(refreshedUser.getLastLoginIp()).isEqualTo("198.51.100.25");

        // Step 5: Verify Refresh Token in PostgreSQL (only SHA-256 hash stored)
        String expectedHash = jwtTokenProvider.hashToken(rawRefreshToken);
        Optional<RefreshToken> storedTokenOpt =
                refreshTokenRepository.findByTokenHashAndRevokedFalse(expectedHash);
        assertThat(storedTokenOpt).isPresent();

        RefreshToken storedToken = storedTokenOpt.get();
        assertThat(storedToken.getUserId()).isEqualTo(userId);
        assertThat(storedToken.getTokenHash()).isEqualTo(expectedHash);
        assertThat(storedToken.getDeviceInfo()).isEqualTo("Mozilla/5.0 (IntegrationTest)");
        assertThat(storedToken.isRevoked()).isFalse();
        assertThat(storedToken.getExpiresAt()).isAfter(Instant.now().plus(6, ChronoUnit.DAYS));
    }

    @Test
    @DisplayName("TC-02: Login with wrong password returns HTTP 401 and creates no tokens")
    void tc02_loginWithInvalidPassword_returns401() throws Exception {
        RegisterRequest registerReq =
                new RegisterRequest("bob@crypto.local", "bob_trader", "SecurePass123");
        mockMvc.perform(
                        post("/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(registerReq)))
                .andExpect(status().isCreated());

        LoginRequest wrongPassReq = new LoginRequest("bob@crypto.local", "WrongPassword123");
        mockMvc.perform(
                        post("/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(wrongPassReq)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andExpect(jsonPath("$.message").value("Invalid email or password"));

        assertThat(refreshTokenRepository.count()).isZero();
    }

    @Test
    @DisplayName("TC-03: Login with non-existent email returns HTTP 401")
    void tc03_loginWithUnregisteredEmail_returns401() throws Exception {
        LoginRequest nonExistentReq = new LoginRequest("ghost@crypto.local", "SecurePass123");
        mockMvc.perform(
                        post("/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(nonExistentReq)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));

        assertThat(refreshTokenRepository.count()).isZero();
    }

    @Test
    @DisplayName("TC-04: Login with un-normalized email succeeds via lowercase and trimming")
    void tc04_loginWithUnNormalizedEmail_succeeds() throws Exception {
        RegisterRequest registerReq =
                new RegisterRequest("charlie@crypto.local", "charlie_trader", "SecurePass123");
        mockMvc.perform(
                        post("/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(registerReq)))
                .andExpect(status().isCreated());

        LoginRequest unNormalizedReq =
                new LoginRequest("  CHARLIE@CRYPTO.LOCAL  ", "SecurePass123");
        mockMvc.perform(
                        post("/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(unNormalizedReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").isString());
    }

    @Test
    @DisplayName("TC-05: Login with disabled account returns HTTP 401")
    void tc05_loginWithDisabledAccount_returns401() throws Exception {
        RegisterRequest registerReq =
                new RegisterRequest("disabled@crypto.local", "disabled_user", "SecurePass123");
        mockMvc.perform(
                        post("/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(registerReq)))
                .andExpect(status().isCreated());

        User user = userRepository.findByEmail("disabled@crypto.local").orElseThrow();
        user.setEnabled(false);
        userRepository.save(user);

        LoginRequest loginReq = new LoginRequest("disabled@crypto.local", "SecurePass123");
        mockMvc.perform(
                        post("/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(loginReq)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));

        assertThat(refreshTokenRepository.count()).isZero();
    }

    @Test
    @DisplayName(
            "TC-06: Login with long X-Forwarded-For IP truncates to 45 chars and succeeds without 500")
    void tc06_loginWithLongClientIp_truncatesAndSucceedsWithout500() throws Exception {
        RegisterRequest registerReq =
                new RegisterRequest("david@crypto.local", "david_trader", "SecurePass123");
        mockMvc.perform(
                        post("/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(registerReq)))
                .andExpect(status().isCreated());

        String longIp =
                "2001:0db8:85a3:0000:0000:8a2e:0370:7334:extra:very:long:spoofed:ip:address";
        LoginRequest loginReq = new LoginRequest("david@crypto.local", "SecurePass123");

        mockMvc.perform(
                        post("/login")
                                .header("X-Forwarded-For", longIp)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(loginReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").isString());

        User user = userRepository.findByEmail("david@crypto.local").orElseThrow();
        assertThat(user.getLastLoginIp()).isNotNull();
        assertThat(user.getLastLoginIp()).hasSize(45);
        assertThat(longIp).startsWith(user.getLastLoginIp());
    }
}
