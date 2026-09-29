package com.cryptoexchange.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.auth.domain.User;
import com.cryptoexchange.auth.domain.UserRole;
import com.cryptoexchange.auth.dto.RegisterRequest;
import com.cryptoexchange.auth.repository.UserRepository;
import com.cryptoexchange.common.constant.HeaderConstants;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
class RegisterEndpointIT {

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

    @Autowired private PasswordEncoder passwordEncoder;

    @BeforeEach
    void cleanUp() {
        userRepository.deleteAll();
    }

    @Test
    @DisplayName(
            "TC-01: Successful registration persists user with UUID v7 and BCrypt cost 12 hash")
    void tc01_successfulRegistration_persistsUserWithUuidV7AndCost12Hash() throws Exception {
        RegisterRequest request =
                new RegisterRequest("alice@crypto.local", "alice_trader", "SecurePass123");

        long beforeTimestamp = System.currentTimeMillis();

        MvcResult result =
                mockMvc.perform(
                                post("/api/v1/auth/register")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(objectMapper.writeValueAsString(request)))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.data.user.email").value("alice@crypto.local"))
                        .andExpect(jsonPath("$.data.user.username").value("alice_trader"))
                        .andExpect(jsonPath("$.data.user.role").value("ROLE_USER"))
                        .andExpect(jsonPath("$.data.user.emailVerified").value(false))
                        .andExpect(jsonPath("$.data.user.createdAt").exists())
                        .andExpect(jsonPath("$.data.user.password").doesNotExist())
                        .andExpect(jsonPath("$.data.user.passwordHash").doesNotExist())
                        .andReturn();

        JsonNode responseNode = objectMapper.readTree(result.getResponse().getContentAsString());
        String idString = responseNode.path("data").path("user").path("id").asText();
        UUID userId = UUID.fromString(idString);

        // Verify UUID v7 timestamp prefix (top 48 bits) is close to current time
        long uuidTimestamp = userId.getMostSignificantBits() >>> 16;
        assertThat(uuidTimestamp)
                .isBetween(beforeTimestamp - 5000, System.currentTimeMillis() + 5000);

        // Verify database persistence
        Optional<User> persisted = userRepository.findById(userId);
        assertThat(persisted).isPresent();
        User user = persisted.get();
        assertThat(user.getEmail()).isEqualTo("alice@crypto.local");
        assertThat(user.getUsername()).isEqualTo("alice_trader");
        assertThat(user.getRole()).isEqualTo(UserRole.ROLE_USER);
        assertThat(user.isEmailVerified()).isFalse();
        assertThat(user.isEnabled()).isTrue();

        // Verify BCrypt cost factor 12 ($2a$12$ or $2b$12$)
        assertThat(user.getPasswordHash()).startsWith("$2a$12$");
        assertThat(passwordEncoder.matches("SecurePass123", user.getPasswordHash())).isTrue();
    }

    @Test
    @DisplayName("TC-02: Email normalization trims leading/trailing whitespace and lowercases")
    void tc02_inputNormalization_trimsAndLowercasesEmail() throws Exception {
        RegisterRequest request =
                new RegisterRequest(
                        "  BOB.TRADER@CRYPTO.LOCAL  ", "  bob_trader  ", "SecurePass123");

        mockMvc.perform(
                        post("/api/v1/auth/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.user.email").value("bob.trader@crypto.local"))
                .andExpect(jsonPath("$.data.user.username").value("bob_trader"));

        Optional<User> user = userRepository.findByEmail("bob.trader@crypto.local");
        assertThat(user).isPresent();
        assertThat(user.get().getUsername()).isEqualTo("bob_trader");
    }

    @Test
    @DisplayName("TC-03: Mass assignment prevention ignores unexpected fields in JSON")
    void tc03_massAssignmentPrevention_ignoresExtraFields() throws Exception {
        String jsonPayload =
                """
                {
                    "email": "charlie@crypto.local",
                    "username": "charlie_01",
                    "password": "SecurePass123",
                    "role": "ROLE_ADMIN",
                    "enabled": false,
                    "emailVerified": true
                }
                """;

        mockMvc.perform(
                        post("/api/v1/auth/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(jsonPayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.user.role").value("ROLE_USER"))
                .andExpect(jsonPath("$.data.user.emailVerified").value(false));

        Optional<User> user = userRepository.findByUsernameIgnoreCase("charlie_01");
        assertThat(user).isPresent();
        assertThat(user.get().getRole()).isEqualTo(UserRole.ROLE_USER);
        assertThat(user.get().isEnabled()).isTrue();
        assertThat(user.get().isEmailVerified()).isFalse();
    }

    @Test
    @DisplayName("TC-04: Duplicate email returns HTTP 409 Conflict with USER_ALREADY_EXISTS")
    void tc04_duplicateEmail_returns409Conflict() throws Exception {
        RegisterRequest initial =
                new RegisterRequest("duplicate@crypto.local", "user_one", "SecurePass123");
        mockMvc.perform(
                        post("/api/v1/auth/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(initial)))
                .andExpect(status().isCreated());

        RegisterRequest duplicate =
                new RegisterRequest("duplicate@crypto.local", "user_two", "SecurePass123");
        mockMvc.perform(
                        post("/api/v1/auth/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(duplicate)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.code").value("USER_ALREADY_EXISTS"))
                .andExpect(jsonPath("$.message").value("User with this email already exists"));
    }

    @Test
    @DisplayName("TC-05: Case-insensitive duplicate email returns HTTP 409 Conflict")
    void tc05_caseInsensitiveDuplicateEmail_returns409Conflict() throws Exception {
        RegisterRequest initial =
                new RegisterRequest("case@crypto.local", "case_one", "SecurePass123");
        mockMvc.perform(
                        post("/api/v1/auth/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(initial)))
                .andExpect(status().isCreated());

        RegisterRequest duplicate =
                new RegisterRequest("CASE@CRYPTO.LOCAL", "case_two", "SecurePass123");
        mockMvc.perform(
                        post("/api/v1/auth/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(duplicate)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("USER_ALREADY_EXISTS"));
    }

    @Test
    @DisplayName("TC-06: Duplicate username returns HTTP 409 Conflict")
    void tc06_duplicateUsername_returns409Conflict() throws Exception {
        RegisterRequest initial =
                new RegisterRequest("dan1@crypto.local", "dan_trader", "SecurePass123");
        mockMvc.perform(
                        post("/api/v1/auth/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(initial)))
                .andExpect(status().isCreated());

        RegisterRequest duplicate =
                new RegisterRequest("dan2@crypto.local", "dan_trader", "SecurePass123");
        mockMvc.perform(
                        post("/api/v1/auth/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(duplicate)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.code").value("USER_ALREADY_EXISTS"))
                .andExpect(jsonPath("$.message").value("User with this username already exists"));
    }

    @Test
    @DisplayName("TC-06b: Case-insensitive duplicate username returns HTTP 409 Conflict")
    void tc06b_caseInsensitiveDuplicateUsername_returns409Conflict() throws Exception {
        RegisterRequest initial =
                new RegisterRequest("dan3@crypto.local", "dan_trader_case", "SecurePass123");
        mockMvc.perform(
                        post("/api/v1/auth/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(initial)))
                .andExpect(status().isCreated());

        RegisterRequest duplicate =
                new RegisterRequest("dan4@crypto.local", "DAN_TRADER_CASE", "SecurePass123");
        mockMvc.perform(
                        post("/api/v1/auth/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(duplicate)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.code").value("USER_ALREADY_EXISTS"))
                .andExpect(jsonPath("$.message").value("User with this username already exists"));
    }

    @Test
    @DisplayName("TC-07: Concurrent duplicate registration yields exactly 1x 201 and 1x 409")
    void tc07_concurrentRegistrationSameEmail_allowsExactlyOneSuccess() throws Exception {
        int threads = 2;
        CountDownLatch startLatch = new CountDownLatch(1);
        AtomicInteger createdCount = new AtomicInteger(0);
        AtomicInteger conflictCount = new AtomicInteger(0);

        CompletableFuture<?>[] futures = new CompletableFuture<?>[threads];
        for (int i = 0; i < threads; i++) {
            final int index = i;
            futures[i] =
                    CompletableFuture.runAsync(
                            () -> {
                                try {
                                    startLatch.await();
                                    RegisterRequest req =
                                            new RegisterRequest(
                                                    "concurrent@crypto.local",
                                                    "concurrent_" + index,
                                                    "SecurePass123");
                                    MvcResult res =
                                            mockMvc.perform(
                                                            post("/api/v1/auth/register")
                                                                    .contentType(
                                                                            MediaType
                                                                                    .APPLICATION_JSON)
                                                                    .content(
                                                                            objectMapper
                                                                                    .writeValueAsString(
                                                                                            req)))
                                                    .andReturn();
                                    int status = res.getResponse().getStatus();
                                    if (status == 201) {
                                        createdCount.incrementAndGet();
                                    } else if (status == 409) {
                                        conflictCount.incrementAndGet();
                                    }
                                } catch (Exception e) {
                                    throw new RuntimeException(e);
                                }
                            });
        }

        startLatch.countDown();
        CompletableFuture.allOf(futures).join();

        assertThat(createdCount.get()).isEqualTo(1);
        assertThat(conflictCount.get()).isEqualTo(1);
        assertThat(userRepository.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("TC-08: Password less than 8 chars returns 400 with masked rejected value")
    void tc08_passwordLessThan8Chars_returns400WithMaskedRejectedValue() throws Exception {
        RegisterRequest request = new RegisterRequest("eve@crypto.local", "eve_trader", "Pass1");

        mockMvc.perform(
                        post("/api/v1/auth/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.errors[0].field").value("password"))
                .andExpect(jsonPath("$.errors[0].rejectedValue").value("[PROTECTED]"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"alllowercase123", "ALLUPPERCASE123", "NoDigitsPassword"})
    @DisplayName("TC-09: Password missing complexity requirement returns 400")
    void tc09_passwordMissingComplexity_returns400(String weakPassword) throws Exception {
        RegisterRequest request =
                new RegisterRequest("frank@crypto.local", "frank_01", weakPassword);

        mockMvc.perform(
                        post("/api/v1/auth/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.errors[0].field").value("password"));
    }

    @Test
    @DisplayName("TC-10: Password exceeding 72 characters returns 400 to prevent BCrypt truncation")
    void tc10_passwordExceeding72Chars_returns400() throws Exception {
        String longPassword = "Aa1" + "x".repeat(70); // 73 chars
        RegisterRequest request =
                new RegisterRequest("grace@crypto.local", "grace_01", longPassword);

        mockMvc.perform(
                        post("/api/v1/auth/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.errors[0].field").value("password"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"invalid-email", "user@", "@crypto.local", ""})
    @DisplayName("TC-11: Invalid email format returns 400")
    void tc11_invalidEmailFormat_returns400(String invalidEmail) throws Exception {
        RegisterRequest request = new RegisterRequest(invalidEmail, "valid_user", "SecurePass123");

        mockMvc.perform(
                        post("/api/v1/auth/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.errors[0].field").value("email"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "ab",
                "user name",
                "user@name",
                "user-name",
                "toolongusername12345678901234567890123456789012345678901"
            })
    @DisplayName("TC-12: Invalid username format returns 400")
    void tc12_invalidUsernameFormat_returns400(String invalidUsername) throws Exception {
        RegisterRequest request =
                new RegisterRequest("valid@crypto.local", invalidUsername, "SecurePass123");

        mockMvc.perform(
                        post("/api/v1/auth/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.errors[0].field").value("username"));
    }

    @Test
    @DisplayName("TC-13: Empty JSON body returns 400 with field errors")
    void tc13_emptyBody_returns400WithFieldErrors() throws Exception {
        mockMvc.perform(
                        post("/api/v1/auth/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.errors.length()").value(3));
    }

    @Test
    @DisplayName("TC-14: X-Trace-Id header is preserved in ApiErrorResponse")
    void tc14_preservesTraceIdHeader_inErrorResponse() throws Exception {
        RegisterRequest request =
                new RegisterRequest("invalid-email", "valid_user", "SecurePass123");

        mockMvc.perform(
                        post("/api/v1/auth/register")
                                .header(HeaderConstants.X_TRACE_ID, "trace-corr-998877")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.traceId").value("trace-corr-998877"));
    }

    @Test
    @DisplayName("TC-15: Registration via Gateway rewritten path /register succeeds")
    void tc15_registrationViaGatewayRewrittenPath_succeeds() throws Exception {
        RegisterRequest request =
                new RegisterRequest("gateway@crypto.local", "gateway_user", "SecurePass123");

        mockMvc.perform(
                        post("/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.user.email").value("gateway@crypto.local"))
                .andExpect(jsonPath("$.data.user.username").value("gateway_user"));
    }

    @Test
    @DisplayName("TC-16: Password under 72 chars but exceeding 72 UTF-8 bytes returns 400")
    void tc16_passwordExceeding72Utf8Bytes_returns400() throws Exception {
        String multiBytePassword = "Aa1" + "ộ".repeat(35);
        RegisterRequest request =
                new RegisterRequest("utf8@crypto.local", "utf8_user", multiBytePassword);

        mockMvc.perform(
                        post("/api/v1/auth/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.errors[0].field").value("password"))
                .andExpect(
                        jsonPath("$.errors[0].message")
                                .value("Password must not exceed 72 bytes in UTF-8 encoding"));
    }

    @Test
    @DisplayName("TC-17: RegisterRequest toString() masks password to avoid log leakage")
    void tc17_registerRequestToString_masksPassword() {
        RegisterRequest req =
                new RegisterRequest("leak@crypto.local", "leak_user", "SensitivePass123");
        assertThat(req.toString()).contains("[PROTECTED]").doesNotContain("SensitivePass123");
    }
}
