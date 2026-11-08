package com.cryptoexchange.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.auth.config.JwtProperties;
import com.cryptoexchange.auth.domain.RefreshToken;
import com.cryptoexchange.auth.domain.User;
import com.cryptoexchange.auth.dto.LoginRequest;
import com.cryptoexchange.auth.dto.LogoutRequest;
import com.cryptoexchange.auth.dto.RefreshTokenRequest;
import com.cryptoexchange.auth.dto.RegisterRequest;
import com.cryptoexchange.auth.repository.RefreshTokenRepository;
import com.cryptoexchange.auth.repository.UserRepository;
import com.cryptoexchange.auth.security.JwtTokenProvider;
import com.cryptoexchange.common.constant.HeaderConstants;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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

/**
 * End-to-end integration tests for user logout and refresh token revocation endpoint POST /logout
 * and POST /api/v1/auth/logout per Issue #117 and ADR 0021.
 */
@SpringBootTest
@AutoConfigureMockMvc
class LogoutEndpointIT {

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
        if (container != null && container.isRunning()) {
            container.stop();
        }
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private UserRepository userRepository;
    @Autowired private RefreshTokenRepository refreshTokenRepository;
    @Autowired private JwtTokenProvider jwtTokenProvider;
    @Autowired private com.cryptoexchange.auth.config.JwtProperties jwtProperties;

    @BeforeEach
    void cleanDatabase() {
        refreshTokenRepository.deleteAll();
        userRepository.deleteAll();
    }

    private record UserAuth(UUID userId, String accessToken, String refreshToken) {}

    private UserAuth registerAndLogin(String email, String username, String password)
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

        JsonNode root = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        String accessToken = root.path("data").path("accessToken").asText();
        String refreshToken = root.path("data").path("refreshToken").asText();

        User user = userRepository.findByEmail(email.toLowerCase()).orElseThrow();
        return new UserAuth(user.getId(), accessToken, refreshToken);
    }

    @Test
    @DisplayName("Valid logout revokes refresh token in database and returns HTTP 204 No Content")
    void logout_withValidActiveToken_revokesTokenInDatabaseAndReturns204() throws Exception {
        UserAuth auth = registerAndLogin("trader1@crypto.local", "trader_one", "Password123!");

        String rawToken = auth.refreshToken();
        String tokenHash = jwtTokenProvider.hashToken(rawToken);

        Optional<RefreshToken> beforeLogout = refreshTokenRepository.findByTokenHash(tokenHash);
        assertThat(beforeLogout).isPresent();
        assertThat(beforeLogout.get().isRevoked()).isFalse();

        LogoutRequest logoutReq = new LogoutRequest(rawToken);
        mockMvc.perform(
                        post("/logout")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(logoutReq)))
                .andExpect(status().isNoContent());

        Optional<RefreshToken> afterLogout = refreshTokenRepository.findByTokenHash(tokenHash);
        assertThat(afterLogout).isPresent();
        assertThat(afterLogout.get().isRevoked()).isTrue();
    }

    @Test
    @DisplayName("Attempting to refresh after logout returns HTTP 401 Unauthorized")
    void refreshToken_afterLogout_returns401Unauthorized() throws Exception {
        UserAuth auth = registerAndLogin("trader2@crypto.local", "trader_two", "Password123!");

        String rawToken = auth.refreshToken();
        LogoutRequest logoutReq = new LogoutRequest(rawToken);

        mockMvc.perform(
                        post("/logout")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(logoutReq)))
                .andExpect(status().isNoContent());

        // Attempting to refresh with the revoked token must fail with 401
        RefreshTokenRequest refreshReq = new RefreshTokenRequest(rawToken);
        mockMvc.perform(
                        post("/refresh")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(refreshReq)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName(
            "Subsequent logout with already-revoked or non-existent token remains idempotent (returns HTTP 204)")
    void logout_repeatedOrNonExistentToken_isIdempotentAndReturns204() throws Exception {
        UserAuth auth = registerAndLogin("trader3@crypto.local", "trader_three", "Password123!");

        String rawToken = auth.refreshToken();
        LogoutRequest logoutReq = new LogoutRequest(rawToken);

        // 1. First logout
        mockMvc.perform(
                        post("/logout")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(logoutReq)))
                .andExpect(status().isNoContent());

        // 2. Second logout with the already-revoked token (idempotent)
        mockMvc.perform(
                        post("/logout")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(logoutReq)))
                .andExpect(status().isNoContent());

        // 3. Logout with non-existent token (idempotent, anti-enumeration)
        LogoutRequest nonExistentReq = new LogoutRequest("non-existent-random-token-999");
        mockMvc.perform(
                        post("/logout")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(nonExistentReq)))
                .andExpect(status().isNoContent());
    }

    @Test
    @DisplayName(
            "End-to-end token chain flow: login -> refresh -> logout -> verify all tokens fail")
    void logout_endToEndTokenChain_invalidatesAllOldAndNewTokens() throws Exception {
        UserAuth auth = registerAndLogin("trader4@crypto.local", "trader_four", "Password123!");

        String token1 = auth.refreshToken();

        // Rotate token1 -> receive token2
        RefreshTokenRequest refreshReq = new RefreshTokenRequest(token1);
        MvcResult refreshResult =
                mockMvc.perform(
                                post("/refresh")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(objectMapper.writeValueAsString(refreshReq)))
                        .andExpect(status().isOk())
                        .andReturn();

        JsonNode root = objectMapper.readTree(refreshResult.getResponse().getContentAsString());
        String token2 = root.path("data").path("refreshToken").asText();
        String accessToken2 = root.path("data").path("accessToken").asText();
        assertThat(token2).isNotEqualTo(token1);
        assertThat(accessToken2).isNotBlank();

        // Terminate session by revoking token2
        mockMvc.perform(
                        post("/logout")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(new LogoutRequest(token2))))
                .andExpect(status().isNoContent());

        // 1. Verify token2 fails on /refresh directly because of logout (NOT because of reuse
        // detection)
        mockMvc.perform(
                        post("/refresh")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new RefreshTokenRequest(token2))))
                .andExpect(status().isUnauthorized());

        // Verify token2 is marked revoked in database
        String token2Hash = jwtTokenProvider.hashToken(token2);
        Optional<RefreshToken> token2Entity = refreshTokenRepository.findByTokenHash(token2Hash);
        assertThat(token2Entity).isPresent();
        assertThat(token2Entity.get().isRevoked()).isTrue();

        // 2. Stateless access token remains valid until expiry (per ADR-0021)
        mockMvc.perform(get("/me").header(HeaderConstants.AUTHORIZATION, "Bearer " + accessToken2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.email").value("trader4@crypto.local"));

        // 3. Verify old rotated token1 also fails when submitted to refresh
        mockMvc.perform(
                        post("/refresh")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new RefreshTokenRequest(token1))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName(
            "Logout with expired Bearer token in header bypasses security filter and returns HTTP 204")
    void logout_withExpiredBearerTokenInHeader_bypassesFilterAndReturns204() throws Exception {
        UserAuth auth = registerAndLogin("trader5@crypto.local", "trader_five", "Password123!");

        // Issue an expired access token using the application's genuine RSA keys
        JwtProperties expiredProps =
                new JwtProperties(
                        -10,
                        jwtProperties.refreshTokenExpirationSeconds(),
                        jwtProperties.issuer(),
                        jwtProperties.privateKey(),
                        jwtProperties.publicKey());
        JwtTokenProvider expiredProvider = new JwtTokenProvider(expiredProps);
        User user = userRepository.findByEmail("trader5@crypto.local").orElseThrow();
        String expiredAccessToken = expiredProvider.generateAccessToken(user);

        LogoutRequest logoutReq = new LogoutRequest(auth.refreshToken());

        // Even though Authorization header contains an expired JWT, logout must succeed
        mockMvc.perform(
                        post("/logout")
                                .header("Authorization", "Bearer " + expiredAccessToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(logoutReq)))
                .andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("Direct call to /api/v1/auth/logout succeeds with HTTP 204")
    void logout_withPrefixedPath_succeedsWith204() throws Exception {
        UserAuth auth = registerAndLogin("trader6@crypto.local", "trader_six", "Password123!");

        mockMvc.perform(
                        post("/api/v1/auth/logout")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new LogoutRequest(auth.refreshToken()))))
                .andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("POST /logout with blank or oversized token returns HTTP 400 Bad Request")
    void logout_withInvalidPayload_returns400BadRequest() throws Exception {
        // Blank token
        mockMvc.perform(
                        post("/logout")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"refreshToken\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));

        // Oversized token (> 255 chars)
        mockMvc.perform(
                        post("/logout")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"refreshToken\":\"" + "x".repeat(256) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }
}
