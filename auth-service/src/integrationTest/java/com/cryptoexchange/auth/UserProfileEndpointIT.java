package com.cryptoexchange.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.auth.domain.TwoFactorSecret;
import com.cryptoexchange.auth.domain.User;
import com.cryptoexchange.auth.dto.LoginRequest;
import com.cryptoexchange.auth.dto.RegisterRequest;
import com.cryptoexchange.auth.dto.UpdateProfileRequest;
import com.cryptoexchange.auth.repository.RefreshTokenRepository;
import com.cryptoexchange.auth.repository.TwoFactorSecretRepository;
import com.cryptoexchange.auth.repository.UserRepository;
import com.cryptoexchange.common.constant.HeaderConstants;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
class UserProfileEndpointIT {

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

    @BeforeEach
    void cleanUp() {
        twoFactorSecretRepository.deleteAll();
        refreshTokenRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    @DisplayName("TC-01: End-to-end flow: Register -> Login -> GET /me with Bearer token")
    void tc01_registerLoginAndGetProfile_returnsProfileWithBearerToken() throws Exception {
        RegisterRequest registerReq =
                new RegisterRequest("alice@crypto.local", "alice_trader", "SecurePass123");
        mockMvc.perform(
                        post("/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(registerReq)))
                .andExpect(status().isCreated());

        LoginRequest loginReq = new LoginRequest("alice@crypto.local", "SecurePass123");
        MvcResult loginResult =
                mockMvc.perform(
                                post("/login")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(objectMapper.writeValueAsString(loginReq)))
                        .andExpect(status().isOk())
                        .andReturn();

        JsonNode loginBody = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        String accessToken = loginBody.get("data").get("accessToken").asText();
        assertThat(accessToken).isNotBlank();

        User user = userRepository.findByEmail("alice@crypto.local").orElseThrow();

        mockMvc.perform(get("/me").header(HeaderConstants.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(user.getId().toString()))
                .andExpect(jsonPath("$.data.email").value("alice@crypto.local"))
                .andExpect(jsonPath("$.data.username").value("alice_trader"))
                .andExpect(jsonPath("$.data.role").value("ROLE_USER"))
                .andExpect(jsonPath("$.data.nickname").value(nullValue()))
                .andExpect(jsonPath("$.data.emailVerified").value(false))
                .andExpect(jsonPath("$.data.twoFactorEnabled").value(false))
                .andExpect(jsonPath("$.data.password").doesNotExist())
                .andExpect(jsonPath("$.data.passwordHash").doesNotExist());
    }

    @Test
    @DisplayName("TC-02: GET /me with trusted Gateway X-User-Id header")
    void tc02_getProfileWithGatewayHeader_returnsProfile() throws Exception {
        RegisterRequest registerReq =
                new RegisterRequest("bob@crypto.local", "bob_trader", "SecurePass123");
        mockMvc.perform(
                        post("/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(registerReq)))
                .andExpect(status().isCreated());

        User user = userRepository.findByEmail("bob@crypto.local").orElseThrow();

        mockMvc.perform(
                        get("/me")
                                .header(HeaderConstants.X_USER_ID, user.getId().toString())
                                .header(HeaderConstants.X_USER_ROLE, "ROLE_USER"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(user.getId().toString()))
                .andExpect(jsonPath("$.data.email").value("bob@crypto.local"))
                .andExpect(jsonPath("$.data.username").value("bob_trader"));
    }

    @Test
    @DisplayName("TC-03: GET /me accurately reflects 2FA enablement status")
    void tc03_getProfileWith2FAEnabled_returnsTwoFactorEnabledTrue() throws Exception {
        RegisterRequest registerReq =
                new RegisterRequest("charlie@crypto.local", "charlie_trader", "SecurePass123");
        mockMvc.perform(
                        post("/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(registerReq)))
                .andExpect(status().isCreated());

        User user = userRepository.findByEmail("charlie@crypto.local").orElseThrow();

        TwoFactorSecret secret = TwoFactorSecret.create(user.getId(), "encrypted_totp_secret_key");
        secret.enable();
        twoFactorSecretRepository.save(secret);

        mockMvc.perform(get("/me").header(HeaderConstants.X_USER_ID, user.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.twoFactorEnabled").value(true));
    }

    @Test
    @DisplayName("TC-04: GET /me returns 401 when user account is deactivated/disabled")
    void tc04_getProfileWithDisabledUser_returns401() throws Exception {
        RegisterRequest registerReq =
                new RegisterRequest("disabled@crypto.local", "disabled_user", "SecurePass123");
        mockMvc.perform(
                        post("/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(registerReq)))
                .andExpect(status().isCreated());

        User user = userRepository.findByEmail("disabled@crypto.local").orElseThrow();
        user.deactivate();
        userRepository.save(user);

        mockMvc.perform(get("/me").header(HeaderConstants.X_USER_ID, user.getId().toString()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.message").value("User account not found or inactive"));
    }

    @Test
    @DisplayName("TC-05: GET /me returns 401 when user account is soft-deleted")
    void tc05_getProfileWithSoftDeletedUser_returns401() throws Exception {
        RegisterRequest registerReq =
                new RegisterRequest("deleted@crypto.local", "deleted_user", "SecurePass123");
        mockMvc.perform(
                        post("/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(registerReq)))
                .andExpect(status().isCreated());

        User user = userRepository.findByEmail("deleted@crypto.local").orElseThrow();
        user.softDelete();
        userRepository.save(user);

        mockMvc.perform(get("/me").header(HeaderConstants.X_USER_ID, user.getId().toString()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("TC-06: GET /api/v1/auth/me returns 200 for direct unrewritten route")
    void tc06_getProfileDirectApiPath_returnsProfile() throws Exception {
        RegisterRequest registerReq =
                new RegisterRequest("direct@crypto.local", "direct_user", "SecurePass123");
        mockMvc.perform(
                        post("/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(registerReq)))
                .andExpect(status().isCreated());

        User user = userRepository.findByEmail("direct@crypto.local").orElseThrow();

        mockMvc.perform(
                        get("/api/v1/auth/me")
                                .header(HeaderConstants.X_USER_ID, user.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(user.getId().toString()));
    }

    @Test
    @DisplayName(
            "TC-07: End-to-end flow: Register -> Login -> PATCH /me -> GET /me confirms updated nickname")
    void tc07_patchProfileWithBearerToken_updatesNicknameSuccessfully() throws Exception {
        RegisterRequest registerReq =
                new RegisterRequest("trader_alice@crypto.local", "alice_p", "SecurePass123");
        mockMvc.perform(
                        post("/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(registerReq)))
                .andExpect(status().isCreated());

        LoginRequest loginReq = new LoginRequest("trader_alice@crypto.local", "SecurePass123");
        MvcResult loginResult =
                mockMvc.perform(
                                post("/login")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(objectMapper.writeValueAsString(loginReq)))
                        .andExpect(status().isOk())
                        .andReturn();

        JsonNode loginBody = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        String accessToken = loginBody.get("data").get("accessToken").asText();

        mockMvc.perform(get("/me").header(HeaderConstants.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value(nullValue()));

        UpdateProfileRequest updateReq = new UpdateProfileRequest("Alice The Trader");
        mockMvc.perform(
                        patch("/me")
                                .header(HeaderConstants.AUTHORIZATION, "Bearer " + accessToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(updateReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value("Alice The Trader"));

        mockMvc.perform(get("/me").header(HeaderConstants.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value("Alice The Trader"));

        User user = userRepository.findByEmail("trader_alice@crypto.local").orElseThrow();
        assertThat(user.getNickname()).isEqualTo("Alice The Trader");
    }

    @Test
    @DisplayName("TC-08: PATCH /me with trusted Gateway X-User-Id header")
    void tc08_patchProfileWithGatewayHeader_updatesNicknameSuccessfully() throws Exception {
        RegisterRequest registerReq =
                new RegisterRequest("trader_bob@crypto.local", "bob_p", "SecurePass123");
        mockMvc.perform(
                        post("/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(registerReq)))
                .andExpect(status().isCreated());

        User user = userRepository.findByEmail("trader_bob@crypto.local").orElseThrow();

        UpdateProfileRequest updateReq = new UpdateProfileRequest("Bob Master");
        mockMvc.perform(
                        patch("/me")
                                .header(HeaderConstants.X_USER_ID, user.getId().toString())
                                .header(HeaderConstants.X_USER_ROLE, "ROLE_USER")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(updateReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value("Bob Master"));

        User updatedUser = userRepository.findById(user.getId()).orElseThrow();
        assertThat(updatedUser.getNickname()).isEqualTo("Bob Master");
    }

    @Test
    @DisplayName("TC-09: PATCH /me with invalid payload returns 400 INVALID_INPUT")
    void tc09_patchProfileWithInvalidPayload_returns400() throws Exception {
        RegisterRequest registerReq =
                new RegisterRequest("trader_charlie@crypto.local", "charlie_p", "SecurePass123");
        mockMvc.perform(
                        post("/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(registerReq)))
                .andExpect(status().isCreated());

        User user = userRepository.findByEmail("trader_charlie@crypto.local").orElseThrow();

        // XSS payload
        mockMvc.perform(
                        patch("/me")
                                .header(HeaderConstants.X_USER_ID, user.getId().toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"nickname\":\"<script>alert(1)</script>\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));

        // Empty body
        mockMvc.perform(
                        patch("/me")
                                .header(HeaderConstants.X_USER_ID, user.getId().toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    @Test
    @DisplayName("TC-10: PATCH /me returns 401 when user account is deactivated or soft-deleted")
    void tc10_patchProfileWithDisabledOrSoftDeletedUser_returns401() throws Exception {
        RegisterRequest registerReq =
                new RegisterRequest("disabled_p@crypto.local", "disabled_p", "SecurePass123");
        mockMvc.perform(
                        post("/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(registerReq)))
                .andExpect(status().isCreated());

        User user = userRepository.findByEmail("disabled_p@crypto.local").orElseThrow();
        user.deactivate();
        userRepository.save(user);

        UpdateProfileRequest updateReq = new UpdateProfileRequest("Should Fail");
        mockMvc.perform(
                        patch("/me")
                                .header(HeaderConstants.X_USER_ID, user.getId().toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(updateReq)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName(
            "TC-11: PATCH /me without credentials or with invalid token returns 401 UNAUTHORIZED")
    void tc11_patchProfileWithoutAuthOrInvalidToken_returns401() throws Exception {
        UpdateProfileRequest updateReq = new UpdateProfileRequest("No Auth");
        mockMvc.perform(
                        patch("/me")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(updateReq)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        mockMvc.perform(
                        patch("/me")
                                .header(
                                        HeaderConstants.AUTHORIZATION,
                                        "Bearer invalid.malformed.token")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(updateReq)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("TOKEN_INVALID"));
    }

    @Test
    @DisplayName("TC-12: PATCH /api/v1/auth/me returns 200 for direct unrewritten route")
    void tc12_patchProfileDirectApiPath_returns200() throws Exception {
        RegisterRequest registerReq =
                new RegisterRequest("direct_p@crypto.local", "direct_p", "SecurePass123");
        mockMvc.perform(
                        post("/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(registerReq)))
                .andExpect(status().isCreated());

        User user = userRepository.findByEmail("direct_p@crypto.local").orElseThrow();

        UpdateProfileRequest updateReq = new UpdateProfileRequest("Direct Patch");
        mockMvc.perform(
                        patch("/api/v1/auth/me")
                                .header(HeaderConstants.X_USER_ID, user.getId().toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(updateReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value("Direct Patch"));
    }
}
