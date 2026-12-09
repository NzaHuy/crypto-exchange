package com.cryptoexchange.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.auth.domain.User;
import com.cryptoexchange.auth.dto.Login2faRequest;
import com.cryptoexchange.auth.dto.LoginRequest;
import com.cryptoexchange.auth.dto.RegisterRequest;
import com.cryptoexchange.auth.dto.TwoFactorVerifyRequest;
import com.cryptoexchange.auth.repository.BackupCodeRepository;
import com.cryptoexchange.auth.repository.RefreshTokenRepository;
import com.cryptoexchange.auth.repository.TwoFactorChallengeRepository;
import com.cryptoexchange.auth.repository.TwoFactorSecretRepository;
import com.cryptoexchange.auth.repository.UserRepository;
import com.cryptoexchange.auth.security.JwtTokenProvider;
import com.cryptoexchange.auth.util.TotpVerifier;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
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
@DisplayName("Login2faEndpointIT Integration Tests")
class Login2faEndpointIT {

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
    @Autowired private JwtTokenProvider jwtTokenProvider;
    @Autowired private UserRepository userRepository;
    @Autowired private RefreshTokenRepository refreshTokenRepository;
    @Autowired private TwoFactorSecretRepository twoFactorSecretRepository;
    @Autowired private TwoFactorChallengeRepository twoFactorChallengeRepository;
    @Autowired private BackupCodeRepository backupCodeRepository;

    @BeforeEach
    void cleanUp() {
        twoFactorChallengeRepository.deleteAll();
        backupCodeRepository.deleteAll();
        twoFactorSecretRepository.deleteAll();
        refreshTokenRepository.deleteAll();
        userRepository.deleteAll();
    }

    private record TwoFactorContext(String secret, List<String> backupCodes) {}

    private TwoFactorContext registerAndEnable2fa(String email, String username, String password)
            throws Exception {
        mockMvc.perform(
                        post("/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new RegisterRequest(email, username, password))))
                .andExpect(status().isCreated());

        MvcResult loginResult =
                mockMvc.perform(
                                post("/login")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                objectMapper.writeValueAsString(
                                                        new LoginRequest(email, password))))
                        .andExpect(status().isOk())
                        .andReturn();
        String accessToken =
                objectMapper
                        .readTree(loginResult.getResponse().getContentAsString())
                        .path("data")
                        .path("accessToken")
                        .asText();

        MvcResult setupResult =
                mockMvc.perform(
                                post("/2fa/setup")
                                        .header("Authorization", "Bearer " + accessToken)
                                        .accept(MediaType.APPLICATION_JSON))
                        .andExpect(status().isOk())
                        .andReturn();
        JsonNode setupData =
                objectMapper.readTree(setupResult.getResponse().getContentAsString()).path("data");
        String secret = setupData.path("secret").asText();
        List<String> backupCodes = new ArrayList<>();
        setupData.path("backupCodes").forEach(node -> backupCodes.add(node.asText()));

        // Verify with T-30s code so current time step remains unused for subsequent login tests
        String enrollCode = TotpVerifier.generateCode(secret, Instant.now().minusSeconds(30));
        mockMvc.perform(
                        post("/2fa/verify")
                                .header("Authorization", "Bearer " + accessToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new TwoFactorVerifyRequest(enrollCode))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(true));

        return new TwoFactorContext(secret, backupCodes);
    }

    private String initiateChallengedLogin(String email, String password) throws Exception {
        MvcResult result =
                mockMvc.perform(
                                post("/login")
                                        .header("X-Forwarded-For", "203.0.113.10")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                objectMapper.writeValueAsString(
                                                        new LoginRequest(email, password))))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.requires2FA").value(true))
                        .andExpect(jsonPath("$.data.tempToken").isString())
                        .andExpect(jsonPath("$.data.accessToken").doesNotExist())
                        .andReturn();

        return objectMapper
                .readTree(result.getResponse().getContentAsString())
                .path("data")
                .path("tempToken")
                .asText();
    }

    @Test
    @DisplayName(
            "End-to-end: enable 2FA -> login returns TEMP_2FA (5m TTL) -> /login/2fa issues tokens and blocks replay")
    void endToEnd_challengedLoginWithTotp_andReplayProtection() throws Exception {
        TwoFactorContext ctx =
                registerAndEnable2fa("alice@crypto.local", "alice_trader", "SecurePass123");

        String tempToken = initiateChallengedLogin("alice@crypto.local", "SecurePass123");

        // Verify TEMP_2FA JWT claims
        Claims tempClaims =
                Jwts.parser()
                        .verifyWith(jwtTokenProvider.getPublicKey())
                        .build()
                        .parseSignedClaims(tempToken)
                        .getPayload();
        assertThat(tempClaims.get("type", String.class)).isEqualTo("TEMP_2FA");
        long ttlSeconds =
                (tempClaims.getExpiration().getTime() - tempClaims.getIssuedAt().getTime()) / 1000;
        assertThat(ttlSeconds).isEqualTo(300L);

        // Complete 2FA login via /api/v1/auth/login/2fa
        String validTotp = TotpVerifier.generateCode(ctx.secret(), Instant.now());
        mockMvc.perform(
                        post("/api/v1/auth/login/2fa")
                                .header("X-Forwarded-For", "198.51.100.42")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new Login2faRequest(tempToken, validTotp, null))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").isString())
                .andExpect(jsonPath("$.data.refreshToken").isString())
                .andExpect(jsonPath("$.data.expiresIn").value(900));

        User updatedUser = userRepository.findByEmail("alice@crypto.local").orElseThrow();
        assertThat(updatedUser.getLastLoginIp()).isEqualTo("198.51.100.42");
        assertThat(updatedUser.getLastLoginAt()).isNotNull();

        // Replay attack 1: reusing the same tempToken must fail with 401
        mockMvc.perform(
                        post("/api/v1/auth/login/2fa")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new Login2faRequest(tempToken, validTotp, null))))
                .andExpect(status().isUnauthorized());

        // Replay attack 2: fresh tempToken + same TOTP step must fail with 401
        String secondTempToken = initiateChallengedLogin("alice@crypto.local", "SecurePass123");
        mockMvc.perform(
                        post("/api/v1/auth/login/2fa")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new Login2faRequest(
                                                        secondTempToken, validTotp, null))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Challenge locks out after 5 wrong TOTP attempts and rejects valid code on 6th")
    void login2fa_exhaustsChallengeAfter5WrongAttempts() throws Exception {
        TwoFactorContext ctx =
                registerAndEnable2fa("bob@crypto.local", "bob_trader", "SecurePass123");
        String tempToken = initiateChallengedLogin("bob@crypto.local", "SecurePass123");

        String wrongTotp = TotpVerifier.generateCode(ctx.secret(), Instant.now().minusSeconds(120));
        for (int i = 0; i < 5; i++) {
            mockMvc.perform(
                            post("/login/2fa")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            objectMapper.writeValueAsString(
                                                    new Login2faRequest(
                                                            tempToken, wrongTotp, null))))
                    .andExpect(status().isUnauthorized());
        }

        // 6th attempt with valid TOTP must still return 401 because challenge is exhausted
        String validTotp = TotpVerifier.generateCode(ctx.secret(), Instant.now());
        mockMvc.perform(
                        post("/login/2fa")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new Login2faRequest(tempToken, validTotp, null))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Backup code completes challenged login once and cannot be reused")
    void login2fa_withBackupCode_succeedsOnceThenRejectsReuse() throws Exception {
        TwoFactorContext ctx =
                registerAndEnable2fa("carol@crypto.local", "carol_trader", "SecurePass123");
        String backupCode = ctx.backupCodes().get(0).replace("-", "").toLowerCase();

        String tempToken1 = initiateChallengedLogin("carol@crypto.local", "SecurePass123");
        mockMvc.perform(
                        post("/api/v1/auth/login/2fa")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new Login2faRequest(tempToken1, null, backupCode))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").isString());

        // Reusing the same backup code with a fresh tempToken must return 401
        String tempToken2 = initiateChallengedLogin("carol@crypto.local", "SecurePass123");
        mockMvc.perform(
                        post("/api/v1/auth/login/2fa")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new Login2faRequest(tempToken2, null, backupCode))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Invalid or ACCESS token passed as tempToken returns HTTP 401")
    void login2fa_withMalformedOrWrongTypeTempToken_returns401() throws Exception {
        mockMvc.perform(
                        post("/login/2fa")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new Login2faRequest(
                                                        "not.a.valid.jwt", "123456", null))))
                .andExpect(status().isUnauthorized());

        User dummyUser = User.register("dave@crypto.local", "dave_trader", "$2a$12$dummyHashValue");
        dummyUser.ensureId();
        String accessToken = jwtTokenProvider.generateAccessToken(dummyUser);
        mockMvc.perform(
                        post("/login/2fa")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new Login2faRequest(accessToken, "123456", null))))
                .andExpect(status().isUnauthorized());
    }
}
