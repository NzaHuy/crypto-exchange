package com.cryptoexchange.auth.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.auth.config.SecurityConfig;
import com.cryptoexchange.auth.dto.LoginRequest;
import com.cryptoexchange.auth.dto.LoginResponse;
import com.cryptoexchange.auth.dto.RegisterRequest;
import com.cryptoexchange.auth.dto.UserResponse;
import com.cryptoexchange.auth.exception.GlobalExceptionHandler;
import com.cryptoexchange.auth.security.Http401AuthenticationEntryPoint;
import com.cryptoexchange.auth.security.Http403AccessDeniedHandler;
import com.cryptoexchange.auth.security.JwtTokenProvider;
import com.cryptoexchange.auth.service.AuthService;
import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.DuplicateResourceException;
import com.cryptoexchange.common.exception.UnauthorizedException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = AuthController.class)
@Import({
    SecurityConfig.class,
    GlobalExceptionHandler.class,
    Http401AuthenticationEntryPoint.class,
    Http403AccessDeniedHandler.class
})
class AuthControllerTest {

    @Autowired private MockMvc mockMvc;

    @Autowired private ObjectMapper objectMapper;

    @MockBean private AuthService authService;
    @MockBean private JwtTokenProvider jwtTokenProvider;

    @Test
    @DisplayName("POST /register returns 201 Created and ApiResponse envelope")
    void register_withValidPayload_returns201() throws Exception {
        RegisterRequest request =
                new RegisterRequest("alice@crypto.local", "alice_01", "SecurePass123");
        UUID userId = UUID.randomUUID();
        Instant now = Instant.now();
        UserResponse response =
                new UserResponse(userId, "alice@crypto.local", "alice_01", "ROLE_USER", false, now);

        when(authService.register(any(RegisterRequest.class))).thenReturn(response);

        mockMvc.perform(
                        post("/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.user.id").value(userId.toString()))
                .andExpect(jsonPath("$.data.user.email").value("alice@crypto.local"))
                .andExpect(jsonPath("$.data.user.username").value("alice_01"))
                .andExpect(jsonPath("$.data.user.role").value("ROLE_USER"))
                .andExpect(jsonPath("$.data.user.emailVerified").value(false))
                .andExpect(jsonPath("$.data.user.password").doesNotExist())
                .andExpect(jsonPath("$.data.user.passwordHash").doesNotExist());
    }

    @Test
    @DisplayName("POST /register with invalid password masks rejected value in 400 response")
    void register_withWeakPassword_returns400WithMaskedRejectedValue() throws Exception {
        RegisterRequest request = new RegisterRequest("alice@crypto.local", "alice_01", "weak");

        mockMvc.perform(
                        post("/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.errors[0].field").value("password"))
                .andExpect(jsonPath("$.errors[0].rejectedValue").value("[PROTECTED]"));
    }

    @Test
    @DisplayName("POST /register with duplicate email returns 409 Conflict")
    void register_withDuplicateEmail_returns409() throws Exception {
        RegisterRequest request =
                new RegisterRequest("alice@crypto.local", "alice_01", "SecurePass123");

        when(authService.register(any(RegisterRequest.class)))
                .thenThrow(
                        new DuplicateResourceException(
                                ErrorCode.USER_ALREADY_EXISTS,
                                "User with this email already exists"));

        mockMvc.perform(
                        post("/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.code").value("USER_ALREADY_EXISTS"))
                .andExpect(jsonPath("$.message").value("User with this email already exists"));
    }

    @Test
    @DisplayName("Preserves X-Trace-Id request header in ApiErrorResponse")
    void register_withTraceIdHeader_preservesTraceIdInError() throws Exception {
        RegisterRequest request = new RegisterRequest("invalid-email", "alice_01", "SecurePass123");

        mockMvc.perform(
                        post("/register")
                                .header(HeaderConstants.X_TRACE_ID, "trace-abc-123")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.traceId").value("trace-abc-123"));
    }

    @Test
    @DisplayName("Extracts traceId from W3C traceparent header in ApiErrorResponse")
    void register_withTraceparentHeader_extractsTraceIdInError() throws Exception {
        RegisterRequest request = new RegisterRequest("invalid-email", "alice_01", "SecurePass123");

        mockMvc.perform(
                        post("/register")
                                .header(
                                        HeaderConstants.TRACEPARENT,
                                        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.traceId").value("4bf92f3577b34da6a3ce929d0e0e4736"));
    }

    @Test
    @DisplayName("POST /login with valid credentials returns 200 and token pair")
    void login_withValidCredentials_returns200AndTokenPair() throws Exception {
        LoginRequest request = new LoginRequest("alice@crypto.local", "SecurePass123");
        LoginResponse response = new LoginResponse("mock.access.jwt", "mock.refresh.opaque", 900L);

        when(authService.login(any(LoginRequest.class), any(), any())).thenReturn(response);

        mockMvc.perform(
                        post("/login")
                                .header("User-Agent", "TestBrowser/1.0")
                                .header("X-Forwarded-For", "203.0.113.195")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").value("mock.access.jwt"))
                .andExpect(jsonPath("$.data.refreshToken").value("mock.refresh.opaque"))
                .andExpect(jsonPath("$.data.expiresIn").value(900));
    }

    @Test
    @DisplayName("POST /login with blank email returns 400 Bad Request")
    void login_withBlankEmail_returns400() throws Exception {
        LoginRequest request = new LoginRequest("", "SecurePass123");

        mockMvc.perform(
                        post("/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    @Test
    @DisplayName("POST /login with blank password returns 400 Bad Request")
    void login_withBlankPassword_returns400() throws Exception {
        LoginRequest request = new LoginRequest("alice@crypto.local", "");

        mockMvc.perform(
                        post("/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    @Test
    @DisplayName("POST /login with invalid credentials returns 401 Unauthorized")
    void login_withInvalidCredentials_returns401() throws Exception {
        LoginRequest request = new LoginRequest("alice@crypto.local", "WrongPassword");

        when(authService.login(any(LoginRequest.class), any(), any()))
                .thenThrow(
                        new UnauthorizedException(
                                ErrorCode.INVALID_CREDENTIALS, "Invalid email or password"));

        mockMvc.perform(
                        post("/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andExpect(jsonPath("$.message").value("Invalid email or password"));
    }

    @Test
    @DisplayName("POST /login with password exceeding 72 characters returns 400 Bad Request")
    void login_withPasswordExceeding72Characters_returns400() throws Exception {
        String longPassword = "A".repeat(73);
        LoginRequest request = new LoginRequest("alice@crypto.local", longPassword);

        mockMvc.perform(
                        post("/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.errors[0].field").value("password"));
    }

    @Test
    @DisplayName("POST /login with email exceeding 255 characters returns 400 Bad Request")
    void login_withEmailExceeding255Characters_returns400() throws Exception {
        String longEmail = "a".repeat(250) + "@crypto.local";
        LoginRequest request = new LoginRequest(longEmail, "SecurePass123");

        mockMvc.perform(
                        post("/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.errors[0].field").value("email"));
    }

    @Test
    @DisplayName("POST /register with malformed unreadable body returns 400 Bad Request")
    void register_withMalformedJson_returns400() throws Exception {
        mockMvc.perform(
                        post("/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{malformed-json-payload"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.message").value("Malformed or unreadable request body"));
    }

    @Test
    @DisplayName("Unhandled runtime exception returns 500 Internal Server Error")
    void register_withUnhandledException_returns500() throws Exception {
        RegisterRequest request =
                new RegisterRequest("alice@crypto.local", "alice_01", "SecurePass123");

        when(authService.register(any(RegisterRequest.class)))
                .thenThrow(new RuntimeException("Unexpected database failure"));

        mockMvc.perform(
                        post("/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.code").value("INTERNAL_SERVER_ERROR"))
                .andExpect(jsonPath("$.message").value("An internal server error occurred"));
    }
}
