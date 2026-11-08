package com.cryptoexchange.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.auth.domain.RefreshToken;
import com.cryptoexchange.auth.domain.User;
import com.cryptoexchange.auth.dto.LoginRequest;
import com.cryptoexchange.auth.dto.RefreshTokenRequest;
import com.cryptoexchange.auth.dto.RegisterRequest;
import com.cryptoexchange.auth.repository.RefreshTokenRepository;
import com.cryptoexchange.auth.repository.UserRepository;
import com.cryptoexchange.auth.security.JwtClaims;
import com.cryptoexchange.auth.security.JwtTokenProvider;
import com.cryptoexchange.common.enums.ErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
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
class RefreshTokenEndpointIT {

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
    @DisplayName(
            "Valid refresh token rotates successfully, invalidates old token, and returns new pair")
    void rotateRefreshToken_withValidActiveToken_rotatesAndInvalidatesOldToken() throws Exception {
        UserAuth auth =
                registerAndLogin("alice@crypto.local", "alice_trader", "SecurePassword123!");

        String rawOldToken = auth.refreshToken();
        String oldTokenHash = jwtTokenProvider.hashToken(rawOldToken);

        RefreshTokenRequest refreshReq = new RefreshTokenRequest(rawOldToken);

        MvcResult result =
                mockMvc.perform(
                                post("/refresh")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(objectMapper.writeValueAsString(refreshReq))
                                        .header("User-Agent", "Mozilla/5.0")
                                        .header("X-Forwarded-For", "198.51.100.5"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.accessToken").isString())
                        .andExpect(jsonPath("$.data.refreshToken").isString())
                        .andExpect(jsonPath("$.data.expiresIn").value(900))
                        .andReturn();

        JsonNode root = objectMapper.readTree(result.getResponse().getContentAsString());
        String newAccessToken = root.path("data").path("accessToken").asText();
        String newRefreshToken = root.path("data").path("refreshToken").asText();

        assertThat(newRefreshToken).isNotEqualTo(rawOldToken);

        // Verify new access token is genuine and matches user
        JwtClaims claims = jwtTokenProvider.parseAndValidateAccessToken(newAccessToken);
        assertThat(claims.userId()).isEqualTo(auth.userId());

        // Verify in DB: old token is now revoked
        Optional<RefreshToken> oldDbToken = refreshTokenRepository.findByTokenHash(oldTokenHash);
        assertThat(oldDbToken).isPresent();
        assertThat(oldDbToken.get().isRevoked()).isTrue();

        // Verify in DB: new token is active
        String newTokenHash = jwtTokenProvider.hashToken(newRefreshToken);
        Optional<RefreshToken> newDbToken = refreshTokenRepository.findByTokenHash(newTokenHash);
        assertThat(newDbToken).isPresent();
        assertThat(newDbToken.get().isRevoked()).isFalse();
        assertThat(newDbToken.get().getDeviceInfo()).isEqualTo("Mozilla/5.0");

        // Subsequent rotation with new token succeeds
        RefreshTokenRequest secondRefresh = new RefreshTokenRequest(newRefreshToken);
        mockMvc.perform(
                        post("/api/v1/auth/refresh")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(secondRefresh)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").isString());
    }

    @Test
    @DisplayName(
            "Reuse detection: presenting an already-revoked refresh token revokes all user sessions and returns 401")
    void
            rotateRefreshToken_whenOldRevokedTokenIsReplayed_triggersReuseDetectionAndRevokesAllSessions()
                    throws Exception {
        UserAuth auth = registerAndLogin("bob@crypto.local", "bob_investor", "SecurePassword123!");

        String initialToken = auth.refreshToken();

        // 1. First legitimate rotation
        RefreshTokenRequest firstReq = new RefreshTokenRequest(initialToken);
        MvcResult firstResult =
                mockMvc.perform(
                                post("/refresh")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(objectMapper.writeValueAsString(firstReq)))
                        .andExpect(status().isOk())
                        .andReturn();

        JsonNode root1 = objectMapper.readTree(firstResult.getResponse().getContentAsString());
        String rotatedToken = root1.path("data").path("refreshToken").asText();

        // 2. Replay attack: Attacker presents the initialToken (which is now revoked)
        RefreshTokenRequest replayReq = new RefreshTokenRequest(initialToken);
        mockMvc.perform(
                        post("/refresh")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(replayReq))
                                .header("X-Forwarded-For", "203.0.113.88")
                                .header("User-Agent", "HackerBot/1.0"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value(ErrorCode.UNAUTHORIZED.name()))
                .andExpect(jsonPath("$.message").value("Invalid or expired refresh token"));

        // 3. Verify ALL tokens for user are now revoked in DB (including rotatedToken)
        String rotatedHash = jwtTokenProvider.hashToken(rotatedToken);
        Optional<RefreshToken> rotatedDbToken = refreshTokenRepository.findByTokenHash(rotatedHash);
        assertThat(rotatedDbToken).isPresent();
        assertThat(rotatedDbToken.get().isRevoked()).isTrue();

        // 4. Legitimate user trying to use rotatedToken is now blocked
        RefreshTokenRequest blockedReq = new RefreshTokenRequest(rotatedToken);
        mockMvc.perform(
                        post("/refresh")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(blockedReq)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    @DisplayName("Expired refresh token returns 401 UNAUTHORIZED")
    void rotateRefreshToken_withExpiredToken_returns401() throws Exception {
        UserAuth auth =
                registerAndLogin("charlie@crypto.local", "charlie_trader", "SecurePassword123!");

        String rawToken = auth.refreshToken();
        String tokenHash = jwtTokenProvider.hashToken(rawToken);

        // Manually expire token in DB
        RefreshToken token = refreshTokenRepository.findByTokenHash(tokenHash).orElseThrow();
        // create new expired token row
        refreshTokenRepository.delete(token);
        RefreshToken expiredToken =
                RefreshToken.create(
                        auth.userId(),
                        tokenHash,
                        "Device",
                        Instant.now().minus(10, ChronoUnit.MINUTES));
        refreshTokenRepository.save(expiredToken);

        RefreshTokenRequest request = new RefreshTokenRequest(rawToken);
        mockMvc.perform(
                        post("/refresh")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value(ErrorCode.UNAUTHORIZED.name()));
    }

    @Test
    @DisplayName(
            "Simultaneous concurrent refresh requests execute atomic rotation and reuse defense")
    void rotateRefreshToken_concurrentRaceCondition_executesAtomicRotationAndReuseDefense()
            throws Exception {
        UserAuth auth =
                registerAndLogin("david@crypto.local", "david_concurrency", "SecurePassword123!");
        String sharedRefreshToken = auth.refreshToken();

        int threadCount = 2;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch readyLatch = new CountDownLatch(threadCount);
        CountDownLatch startLatch = new CountDownLatch(1);

        List<Integer> statusCodes = Collections.synchronizedList(new ArrayList<>());
        AtomicReference<String> winningResponseBody = new AtomicReference<>();

        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < threadCount; i++) {
            futures.add(
                    executor.submit(
                            () -> {
                                readyLatch.countDown();
                                try {
                                    startLatch.await();
                                    RefreshTokenRequest request =
                                            new RefreshTokenRequest(sharedRefreshToken);
                                    MvcResult result =
                                            mockMvc.perform(
                                                            post("/refresh")
                                                                    .contentType(
                                                                            MediaType
                                                                                    .APPLICATION_JSON)
                                                                    .content(
                                                                            objectMapper
                                                                                    .writeValueAsString(
                                                                                            request)))
                                                    .andReturn();
                                    int status = result.getResponse().getStatus();
                                    statusCodes.add(status);
                                    if (status == 200) {
                                        winningResponseBody.set(
                                                result.getResponse().getContentAsString());
                                    }
                                } catch (Exception e) {
                                    throw new RuntimeException(e);
                                }
                            }));
        }

        // Wait until both threads are ready, then unleash simultaneously
        boolean ready = readyLatch.await(5, TimeUnit.SECONDS);
        assertThat(ready).isTrue();
        startLatch.countDown();

        for (Future<?> future : futures) {
            future.get(10, TimeUnit.SECONDS);
        }
        executor.shutdown();

        // 1. Assert that exactly one request succeeded with 200 and one was rejected with 401
        assertThat(statusCodes).containsExactlyInAnyOrder(200, 401);

        // 2. Assert original token is revoked
        String originalHash = jwtTokenProvider.hashToken(sharedRefreshToken);
        Optional<RefreshToken> originalToken = refreshTokenRepository.findByTokenHash(originalHash);
        assertThat(originalToken).isPresent();
        assertThat(originalToken.get().isRevoked()).isTrue();

        // 3. Assert all tokens for user in DB are revoked due to reuse defense triggered by the 2nd
        // request
        List<RefreshToken> allUserTokens =
                refreshTokenRepository.findAll().stream()
                        .filter(t -> t.getUserId().equals(auth.userId()))
                        .toList();
        assertThat(allUserTokens).hasSizeGreaterThanOrEqualTo(2);
        assertThat(allUserTokens).allMatch(RefreshToken::isRevoked);

        // 4. Assert that the rotated token returned to the winning thread was also revoked in DB
        String winningBody = winningResponseBody.get();
        assertThat(winningBody).isNotNull();
        JsonNode winningRoot = objectMapper.readTree(winningBody);
        String rotatedToken = winningRoot.path("data").path("refreshToken").asText();
        String rotatedHash = jwtTokenProvider.hashToken(rotatedToken);
        Optional<RefreshToken> rotatedDbToken = refreshTokenRepository.findByTokenHash(rotatedHash);
        assertThat(rotatedDbToken).isPresent();
        assertThat(rotatedDbToken.get().isRevoked()).isTrue();

        // 5. Subsequent request with the rotated token is rejected with 401
        RefreshTokenRequest subsequentReq = new RefreshTokenRequest(rotatedToken);
        mockMvc.perform(
                        post("/refresh")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(subsequentReq)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value(ErrorCode.UNAUTHORIZED.name()));
    }
}
