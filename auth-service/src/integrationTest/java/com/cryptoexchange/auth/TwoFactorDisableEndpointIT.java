package com.cryptoexchange.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.auth.domain.User;
import com.cryptoexchange.auth.dto.Login2faRequest;
import com.cryptoexchange.auth.dto.LoginRequest;
import com.cryptoexchange.auth.dto.RefreshTokenRequest;
import com.cryptoexchange.auth.dto.RegisterRequest;
import com.cryptoexchange.auth.dto.TwoFactorDisableRequest;
import com.cryptoexchange.auth.dto.TwoFactorVerifyRequest;
import com.cryptoexchange.auth.repository.BackupCodeRepository;
import com.cryptoexchange.auth.repository.RefreshTokenRepository;
import com.cryptoexchange.auth.repository.TwoFactorChallengeRepository;
import com.cryptoexchange.auth.repository.TwoFactorSecretRepository;
import com.cryptoexchange.auth.repository.UserRepository;
import com.cryptoexchange.auth.util.TotpVerifier;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
@DisplayName("TwoFactorDisableEndpointIT Integration Tests")
class TwoFactorDisableEndpointIT {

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

    private record EnrolledAccount(
            String accessToken, String refreshToken, String secret, List<String> backupCodes) {}

    private EnrolledAccount registerAndEnable2fa(String email, String username, String password)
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
        JsonNode loginData =
                objectMapper.readTree(loginResult.getResponse().getContentAsString()).path("data");
        String accessToken = loginData.path("accessToken").asText();
        String refreshToken = loginData.path("refreshToken").asText();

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

        // Verify with T-30s code so current time step remains unused for subsequent tests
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

        return new EnrolledAccount(accessToken, refreshToken, secret, backupCodes);
    }

    private String initiateChallengedLogin(String email, String password) throws Exception {
        MvcResult result =
                mockMvc.perform(
                                post("/login")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                objectMapper.writeValueAsString(
                                                        new LoginRequest(email, password))))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.requires2FA").value(true))
                        .andReturn();

        return objectMapper
                .readTree(result.getResponse().getContentAsString())
                .path("data")
                .path("tempToken")
                .asText();
    }

    @Test
    @DisplayName(
            "End-to-end: enable 2FA -> login with backup code -> verify code consumed -> disable 2FA purges data and preserves sessions")
    void endToEnd_backupCodeLogin_andDisable2fa_purges2faDataAndPreservesSessions()
            throws Exception {
        EnrolledAccount account =
                registerAndEnable2fa("alice@crypto.local", "alice_trader", "SecurePass123");
        User user = userRepository.findByEmail("alice@crypto.local").orElseThrow();
        String firstBackupCode = account.backupCodes().get(0);

        // 1. Login using backup code
        String tempToken1 = initiateChallengedLogin("alice@crypto.local", "SecurePass123");
        mockMvc.perform(
                        post("/api/v1/auth/login/2fa")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new Login2faRequest(
                                                        tempToken1, null, firstBackupCode))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").isString())
                .andExpect(jsonPath("$.data.refreshToken").isString());

        // 2. Verify backup code marked used (9 unused remaining) and replay fails with 401
        assertThat(backupCodeRepository.findByUserIdAndUsedFalse(user.getId())).hasSize(9);

        String tempToken2 = initiateChallengedLogin("alice@crypto.local", "SecurePass123");
        mockMvc.perform(
                        post("/api/v1/auth/login/2fa")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new Login2faRequest(
                                                        tempToken2, null, firstBackupCode))))
                .andExpect(status().isUnauthorized());

        // 3. Create an extra pending challenge to verify disable purges pending challenges
        String pendingTempToken = initiateChallengedLogin("alice@crypto.local", "SecurePass123");

        // 4. Disable 2FA with valid TOTP code
        String validTotp = TotpVerifier.generateCode(account.secret(), Instant.now());
        mockMvc.perform(
                        post("/api/v1/auth/2fa/disable")
                                .header("Authorization", "Bearer " + account.accessToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new TwoFactorDisableRequest(validTotp))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(false));

        // 5. Verify hard-delete of two_factor_secrets, all backup_codes, and pending challenges
        assertThat(twoFactorSecretRepository.findByUserId(user.getId())).isEmpty();
        assertThat(backupCodeRepository.findAll()).isEmpty();
        assertThat(twoFactorChallengeRepository.findAll().stream().filter(c -> !c.isUsed()))
                .isEmpty();

        // Pending challenge token must fail with 401
        mockMvc.perform(
                        post("/api/v1/auth/login/2fa")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new Login2faRequest(
                                                        pendingTempToken, validTotp, null))))
                .andExpect(status().isUnauthorized());

        // 6. Active refresh token must still work (sessions preserved)
        mockMvc.perform(
                        post("/api/v1/auth/refresh")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new RefreshTokenRequest(account.refreshToken()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").isString());

        // 7. GET /me reports twoFactorEnabled = false
        mockMvc.perform(
                        get("/api/v1/auth/me")
                                .header("Authorization", "Bearer " + account.accessToken())
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.twoFactorEnabled").value(false));

        // 8. Subsequent login succeeds directly without 2FA challenge
        mockMvc.perform(
                        post("/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new LoginRequest(
                                                        "alice@crypto.local", "SecurePass123"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").isString())
                .andExpect(jsonPath("$.data.requires2FA").doesNotExist());

        // 9. Re-enrolling 2FA after deactivation succeeds cleanly
        mockMvc.perform(
                        post("/api/v1/auth/2fa/setup")
                                .header("Authorization", "Bearer " + account.accessToken())
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.secret").isString())
                .andExpect(jsonPath("$.data.backupCodes.length()").value(10));
    }

    @Test
    @DisplayName(
            "POST /2fa/disable with invalid TOTP returns 400 INVALID_2FA_CODE and keeps 2FA enabled")
    void disable2fa_invalidTotp_returns400AndKeeps2faEnabled() throws Exception {
        EnrolledAccount account =
                registerAndEnable2fa("bob@crypto.local", "bob_trader", "SecurePass123");
        String validTotp = TotpVerifier.generateCode(account.secret(), Instant.now());
        String wrongTotp = validTotp.equals("000000") ? "999999" : "000000";

        mockMvc.perform(
                        post("/api/v1/auth/2fa/disable")
                                .header("Authorization", "Bearer " + account.accessToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new TwoFactorDisableRequest(wrongTotp))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_2FA_CODE"));

        // 2FA remains enabled
        mockMvc.perform(
                        get("/api/v1/auth/me")
                                .header("Authorization", "Bearer " + account.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.twoFactorEnabled").value(true));
    }

    @Test
    @DisplayName(
            "POST /2fa/disable rejects TOTP code already consumed by /login/2fa (replay protection)")
    void disable2fa_replayedTotpCode_returns400Invalid2faCode() throws Exception {
        EnrolledAccount account =
                registerAndEnable2fa("carol@crypto.local", "carol_trader", "SecurePass123");
        String tempToken = initiateChallengedLogin("carol@crypto.local", "SecurePass123");

        String currentTotp = TotpVerifier.generateCode(account.secret(), Instant.now());
        mockMvc.perform(
                        post("/api/v1/auth/login/2fa")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new Login2faRequest(tempToken, currentTotp, null))))
                .andExpect(status().isOk());

        // Attempting to reuse the same TOTP step to disable 2FA must be rejected
        mockMvc.perform(
                        post("/api/v1/auth/2fa/disable")
                                .header("Authorization", "Bearer " + account.accessToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new TwoFactorDisableRequest(currentTotp))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_2FA_CODE"));
    }

    @Test
    @DisplayName("POST /2fa/disable returns 400 TWO_FACTOR_NOT_ENABLED when 2FA is not active")
    void disable2fa_whenNotEnabled_returns400TwoFactorNotEnabled() throws Exception {
        mockMvc.perform(
                        post("/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new RegisterRequest(
                                                        "dave@crypto.local",
                                                        "dave_trader",
                                                        "SecurePass123"))))
                .andExpect(status().isCreated());

        MvcResult loginResult =
                mockMvc.perform(
                                post("/login")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                objectMapper.writeValueAsString(
                                                        new LoginRequest(
                                                                "dave@crypto.local",
                                                                "SecurePass123"))))
                        .andExpect(status().isOk())
                        .andReturn();
        String accessToken =
                objectMapper
                        .readTree(loginResult.getResponse().getContentAsString())
                        .path("data")
                        .path("accessToken")
                        .asText();

        mockMvc.perform(
                        post("/api/v1/auth/2fa/disable")
                                .header("Authorization", "Bearer " + accessToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new TwoFactorDisableRequest("123456"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("TWO_FACTOR_NOT_ENABLED"));
    }

    @Test
    @DisplayName("Validation errors on backupCode mask rejectedValue in RFC 7807 error envelope")
    void login2fa_validationErrorOnBackupCode_masksRejectedValue() throws Exception {
        String overlongBackupCode = "SENSITIVE-BACKUP-CODE-12345";

        MvcResult result =
                mockMvc.perform(
                                post("/api/v1/auth/login/2fa")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"tempToken\":\"some.temp.token\",\"backupCode\":\""
                                                        + overlongBackupCode
                                                        + "\"}"))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                        .andExpect(jsonPath("$.errors[0].rejectedValue").value("[PROTECTED]"))
                        .andReturn();

        assertThat(result.getResponse().getContentAsString()).doesNotContain(overlongBackupCode);
    }
}
