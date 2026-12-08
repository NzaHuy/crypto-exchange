package com.cryptoexchange.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.auth.domain.TwoFactorSecret;
import com.cryptoexchange.auth.domain.User;
import com.cryptoexchange.auth.dto.LoginRequest;
import com.cryptoexchange.auth.dto.RegisterRequest;
import com.cryptoexchange.auth.dto.TwoFactorVerifyRequest;
import com.cryptoexchange.auth.repository.BackupCodeRepository;
import com.cryptoexchange.auth.repository.RefreshTokenRepository;
import com.cryptoexchange.auth.repository.TwoFactorSecretRepository;
import com.cryptoexchange.auth.repository.UserRepository;
import com.cryptoexchange.auth.util.TotpVerifier;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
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
@DisplayName("TwoFactorVerifyEndpointIT Integration Tests")
class TwoFactorVerifyEndpointIT {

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

    @Autowired private BackupCodeRepository backupCodeRepository;

    @BeforeEach
    void cleanUp() {
        backupCodeRepository.deleteAll();
        twoFactorSecretRepository.deleteAll();
        refreshTokenRepository.deleteAll();
        userRepository.deleteAll();
    }

    private String registerAndLogin(String email, String username, String password)
            throws Exception {
        RegisterRequest registerReq = new RegisterRequest(email, username, password);
        mockMvc.perform(
                        post("/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(registerReq)))
                .andExpect(status().isCreated());

        LoginRequest loginReq = new LoginRequest(email, password);
        MvcResult loginResult =
                mockMvc.perform(
                                post("/login")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(objectMapper.writeValueAsString(loginReq)))
                        .andExpect(status().isOk())
                        .andReturn();

        JsonNode loginBody = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        return loginBody.get("data").get("accessToken").asText();
    }

    private String setup2faAndReturnSecret(String accessToken) throws Exception {
        MvcResult setupResult =
                mockMvc.perform(
                                post("/2fa/setup")
                                        .header("Authorization", "Bearer " + accessToken)
                                        .accept(MediaType.APPLICATION_JSON))
                        .andExpect(status().isOk())
                        .andReturn();
        JsonNode setupBody = objectMapper.readTree(setupResult.getResponse().getContentAsString());
        return setupBody.get("data").get("secret").asText();
    }

    @Test
    @DisplayName("TC-01: Complete flow setup -> verify enables 2FA in DB and reflects in GET /me")
    void tc01_setupThenVerify_enables2faAndUpdatesProfile() throws Exception {
        String accessToken =
                registerAndLogin("alice@crypto.local", "alice_trader", "SecurePass123");
        String secret = setup2faAndReturnSecret(accessToken);
        String validCode = TotpVerifier.generateCode(secret, Instant.now());

        mockMvc.perform(
                        post("/2fa/verify")
                                .header("Authorization", "Bearer " + accessToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new TwoFactorVerifyRequest(validCode)))
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(true))
                .andExpect(jsonPath("$.data.verifiedAt").isNotEmpty());

        User user = userRepository.findByEmail("alice@crypto.local").orElseThrow();
        TwoFactorSecret savedSecret =
                twoFactorSecretRepository.findByUserId(user.getId()).orElseThrow();
        assertThat(savedSecret.isEnabled()).isTrue();
        assertThat(savedSecret.getVerifiedAt()).isNotNull();

        mockMvc.perform(
                        get("/me")
                                .header("Authorization", "Bearer " + accessToken)
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.twoFactorEnabled").value(true));
    }

    @Test
    @DisplayName("TC-02: Invalid TOTP code is rejected with 400 INVALID_2FA_CODE")
    void tc02_invalidCode_returns400AndKeeps2faDisabled() throws Exception {
        String accessToken = registerAndLogin("bob@crypto.local", "bob_trader", "SecurePass123");
        String secret = setup2faAndReturnSecret(accessToken);
        String validCode = TotpVerifier.generateCode(secret, Instant.now());
        String invalidCode = validCode.equals("000000") ? "999999" : "000000";

        mockMvc.perform(
                        post("/2fa/verify")
                                .header("Authorization", "Bearer " + accessToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new TwoFactorVerifyRequest(invalidCode)))
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_2FA_CODE"));

        User user = userRepository.findByEmail("bob@crypto.local").orElseThrow();
        TwoFactorSecret savedSecret =
                twoFactorSecretRepository.findByUserId(user.getId()).orElseThrow();
        assertThat(savedSecret.isEnabled()).isFalse();
        assertThat(savedSecret.getVerifiedAt()).isNull();
    }

    @Test
    @DisplayName("TC-03: Expired TOTP code outside drift window is rejected with 400")
    void tc03_expiredCode_returns400() throws Exception {
        String accessToken =
                registerAndLogin("carol@crypto.local", "carol_trader", "SecurePass123");
        String secret = setup2faAndReturnSecret(accessToken);
        String expiredCode = TotpVerifier.generateCode(secret, Instant.now().minusSeconds(300));

        mockMvc.perform(
                        post("/2fa/verify")
                                .header("Authorization", "Bearer " + accessToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new TwoFactorVerifyRequest(expiredCode)))
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_2FA_CODE"));
    }

    @Test
    @DisplayName("TC-04: Replay verification after 2FA is already enabled fails with 409 Conflict")
    void tc04_replayVerify_returns409Conflict() throws Exception {
        String accessToken = registerAndLogin("dave@crypto.local", "dave_trader", "SecurePass123");
        String secret = setup2faAndReturnSecret(accessToken);
        String validCode = TotpVerifier.generateCode(secret, Instant.now());

        mockMvc.perform(
                        post("/2fa/verify")
                                .header("Authorization", "Bearer " + accessToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new TwoFactorVerifyRequest(validCode)))
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk());

        mockMvc.perform(
                        post("/2fa/verify")
                                .header("Authorization", "Bearer " + accessToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new TwoFactorVerifyRequest(validCode)))
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.code").value("DUPLICATE_RESOURCE"));
    }

    @Test
    @DisplayName("TC-05: Calling verify before setup returns 404 Not Found")
    void tc05_verifyWithoutSetup_returns404NotFound() throws Exception {
        String accessToken = registerAndLogin("eve@crypto.local", "eve_trader", "SecurePass123");

        mockMvc.perform(
                        post("/2fa/verify")
                                .header("Authorization", "Bearer " + accessToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new TwoFactorVerifyRequest("123456")))
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }
}
