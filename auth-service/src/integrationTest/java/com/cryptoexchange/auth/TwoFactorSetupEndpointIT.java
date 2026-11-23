package com.cryptoexchange.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.auth.domain.BackupCode;
import com.cryptoexchange.auth.domain.TwoFactorSecret;
import com.cryptoexchange.auth.domain.User;
import com.cryptoexchange.auth.dto.LoginRequest;
import com.cryptoexchange.auth.dto.RegisterRequest;
import com.cryptoexchange.auth.repository.BackupCodeRepository;
import com.cryptoexchange.auth.repository.RefreshTokenRepository;
import com.cryptoexchange.auth.repository.TwoFactorSecretRepository;
import com.cryptoexchange.auth.repository.UserRepository;
import com.cryptoexchange.auth.service.TwoFactorEncryptionService;
import com.cryptoexchange.common.constant.HeaderConstants;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("TwoFactorSetupEndpointIT Integration Tests")
class TwoFactorSetupEndpointIT {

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

    @Autowired private TwoFactorEncryptionService twoFactorEncryptionService;

    @Autowired private PasswordEncoder passwordEncoder;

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

    @Test
    @DisplayName(
            "TC-01: Successful 2FA setup with Bearer token persists unverified secret and 10 hashed backup codes")
    void tc01_setup2faWithBearerToken_persistsSecretAndHashedBackupCodes() throws Exception {
        String accessToken =
                registerAndLogin("alice@crypto.local", "alice_trader", "SecurePass123");
        User user = userRepository.findByEmail("alice@crypto.local").orElseThrow();

        MvcResult result =
                mockMvc.perform(
                                post("/2fa/setup")
                                        .header(
                                                HeaderConstants.AUTHORIZATION,
                                                "Bearer " + accessToken)
                                        .accept(MediaType.APPLICATION_JSON))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.secret").isString())
                        .andExpect(jsonPath("$.data.qrCodeUri").isString())
                        .andExpect(jsonPath("$.data.backupCodes").isArray())
                        .andExpect(jsonPath("$.data.backupCodes.length()").value(10))
                        .andReturn();

        JsonNode body =
                objectMapper.readTree(result.getResponse().getContentAsString()).get("data");
        String plainSecret = body.get("secret").asText();
        String qrCodeUri = body.get("qrCodeUri").asText();

        assertThat(plainSecret).hasSize(32).matches("^[A-Z2-7]{32}$");
        assertThat(qrCodeUri)
                .contains("otpauth://totp/CryptoExchange:alice%40crypto.local?")
                .contains("secret=" + plainSecret)
                .contains("issuer=CryptoExchange")
                .contains("algorithm=SHA1")
                .contains("digits=6")
                .contains("period=30");

        // Verify two_factor_secrets row
        TwoFactorSecret secretEntity =
                twoFactorSecretRepository.findByUserId(user.getId()).orElseThrow();
        assertThat(secretEntity.isEnabled()).isFalse();
        assertThat(secretEntity.getVerifiedAt()).isNull();
        assertThat(secretEntity.getSecretEncrypted()).isNotBlank();

        // Verify decrypted secret matches returned plaintext secret
        String decryptedSecret =
                twoFactorEncryptionService.decrypt(secretEntity.getSecretEncrypted());
        assertThat(decryptedSecret).isEqualTo(plainSecret);

        // Verify backup_codes rows
        List<BackupCode> backupCodes = backupCodeRepository.findByUserIdAndUsedFalse(user.getId());
        assertThat(backupCodes).hasSize(10);

        JsonNode codesNode = body.get("backupCodes");
        for (int i = 0; i < 10; i++) {
            String formattedCode = codesNode.get(i).asText();
            assertThat(formattedCode)
                    .matches(
                            "^[23456789ABCDEFGHJKLMNPQRSTUVWXYZ]{4}-[23456789ABCDEFGHJKLMNPQRSTUVWXYZ]{4}$");
            String normalized = formattedCode.replace("-", "");

            // Verify that each returned code matches at least one stored BCrypt hash
            boolean matchesAny =
                    backupCodes.stream()
                            .anyMatch(bc -> passwordEncoder.matches(normalized, bc.getCodeHash()));
            assertThat(matchesAny).isTrue();
        }
    }

    @Test
    @DisplayName("TC-02: Successful 2FA setup with trusted Gateway X-User-Id header")
    void tc02_setup2faWithGatewayHeader_returnsSetupResponse() throws Exception {
        registerAndLogin("bob@crypto.local", "bob_trader", "SecurePass123");
        User user = userRepository.findByEmail("bob@crypto.local").orElseThrow();

        mockMvc.perform(
                        post("/api/v1/auth/2fa/setup")
                                .header(HeaderConstants.X_USER_ID, user.getId().toString())
                                .header(HeaderConstants.X_USER_ROLE, "ROLE_USER")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.secret").isString())
                .andExpect(jsonPath("$.data.qrCodeUri").isString())
                .andExpect(jsonPath("$.data.backupCodes.length()").value(10));

        assertThat(twoFactorSecretRepository.findByUserId(user.getId())).isPresent();
        assertThat(backupCodeRepository.countByUserIdAndUsedFalse(user.getId())).isEqualTo(10);
    }

    @Test
    @DisplayName(
            "TC-03: Re-setup when unverified replaces pending secret and purges old backup codes")
    void tc03_reSetupWhileUnverified_replacesSecretAndPurgesOldCodes() throws Exception {
        String accessToken =
                registerAndLogin("carol@crypto.local", "carol_trader", "SecurePass123");
        User user = userRepository.findByEmail("carol@crypto.local").orElseThrow();

        // First setup
        MvcResult firstResult =
                mockMvc.perform(
                                post("/2fa/setup")
                                        .header(
                                                HeaderConstants.AUTHORIZATION,
                                                "Bearer " + accessToken))
                        .andExpect(status().isOk())
                        .andReturn();
        String firstSecret =
                objectMapper
                        .readTree(firstResult.getResponse().getContentAsString())
                        .get("data")
                        .get("secret")
                        .asText();

        // Second setup (re-enrollment attempt while unverified)
        MvcResult secondResult =
                mockMvc.perform(
                                post("/2fa/setup")
                                        .header(
                                                HeaderConstants.AUTHORIZATION,
                                                "Bearer " + accessToken))
                        .andExpect(status().isOk())
                        .andReturn();
        String secondSecret =
                objectMapper
                        .readTree(secondResult.getResponse().getContentAsString())
                        .get("data")
                        .get("secret")
                        .asText();

        assertThat(secondSecret).isNotEqualTo(firstSecret);

        // Database state verification
        assertThat(twoFactorSecretRepository.count()).isEqualTo(1);
        TwoFactorSecret secretEntity =
                twoFactorSecretRepository.findByUserId(user.getId()).orElseThrow();
        assertThat(secretEntity.isEnabled()).isFalse();
        assertThat(twoFactorEncryptionService.decrypt(secretEntity.getSecretEncrypted()))
                .isEqualTo(secondSecret);

        // Old codes were deleted, exactly 10 new codes remain
        assertThat(backupCodeRepository.countByUserId(user.getId())).isEqualTo(10);
    }

    @Test
    @DisplayName("TC-04: Setup fails with HTTP 409 Conflict when 2FA is already active")
    void tc04_setupWhenAlreadyEnabled_returns409Conflict() throws Exception {
        String accessToken = registerAndLogin("dave@crypto.local", "dave_trader", "SecurePass123");
        User user = userRepository.findByEmail("dave@crypto.local").orElseThrow();

        // Activate 2FA in database
        TwoFactorSecret secret =
                TwoFactorSecret.create(
                        user.getId(),
                        twoFactorEncryptionService.encrypt("EXISTING_ACTIVE_SECRET_KEY"));
        secret.enable();
        twoFactorSecretRepository.save(secret);

        mockMvc.perform(
                        post("/2fa/setup")
                                .header(HeaderConstants.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.code").value("DUPLICATE_RESOURCE"))
                .andExpect(
                        jsonPath("$.message")
                                .value(
                                        "Two-factor authentication is already enabled for this account"));
    }

    @Test
    @DisplayName("TC-05: Setup fails with HTTP 401 Unauthorized when unauthenticated")
    void tc05_setupWithoutAuth_returns401() throws Exception {
        mockMvc.perform(post("/2fa/setup"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName(
            "TC-06: Setup fails with HTTP 401 Unauthorized when user is disabled or soft-deleted")
    void tc06_setupWithDisabledOrDeletedUser_returns401() throws Exception {
        String accessToken = registerAndLogin("eve@crypto.local", "eve_trader", "SecurePass123");
        User user = userRepository.findByEmail("eve@crypto.local").orElseThrow();

        // Deactivate user
        user.deactivate();
        userRepository.save(user);

        mockMvc.perform(
                        post("/2fa/setup")
                                .header(HeaderConstants.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }
}
