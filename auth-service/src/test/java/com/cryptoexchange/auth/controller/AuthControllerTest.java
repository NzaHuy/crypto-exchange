package com.cryptoexchange.auth.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.auth.config.SecurityConfig;
import com.cryptoexchange.auth.dto.RegisterRequest;
import com.cryptoexchange.auth.dto.UserResponse;
import com.cryptoexchange.auth.exception.GlobalExceptionHandler;
import com.cryptoexchange.auth.service.AuthService;
import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.DuplicateResourceException;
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
@Import({SecurityConfig.class, GlobalExceptionHandler.class})
class AuthControllerTest {

    @Autowired private MockMvc mockMvc;

    @Autowired private ObjectMapper objectMapper;

    @MockBean private AuthService authService;

    @Test
    @DisplayName("POST /api/v1/auth/register returns 201 Created and ApiResponse envelope")
    void register_withValidPayload_returns201() throws Exception {
        RegisterRequest request =
                new RegisterRequest("alice@crypto.local", "alice_01", "SecurePass123");
        UUID userId = UUID.randomUUID();
        Instant now = Instant.now();
        UserResponse response =
                new UserResponse(userId, "alice@crypto.local", "alice_01", "ROLE_USER", false, now);

        when(authService.register(any(RegisterRequest.class))).thenReturn(response);

        mockMvc.perform(
                        post("/api/v1/auth/register")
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
    @DisplayName("POST /register (rewritten by Gateway) returns 201 Created and {data: {user}}")
    void register_viaGatewayRewrittenPath_returns201() throws Exception {
        RegisterRequest request =
                new RegisterRequest("bob@crypto.local", "bob_01", "SecurePass123");
        UUID userId = UUID.randomUUID();
        Instant now = Instant.now();
        UserResponse response =
                new UserResponse(userId, "bob@crypto.local", "bob_01", "ROLE_USER", false, now);

        when(authService.register(any(RegisterRequest.class))).thenReturn(response);

        mockMvc.perform(
                        post("/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.user.id").value(userId.toString()))
                .andExpect(jsonPath("$.data.user.email").value("bob@crypto.local"));
    }

    @Test
    @DisplayName(
            "POST /api/v1/auth/register with invalid password masks rejected value in 400 response")
    void register_withWeakPassword_returns400WithMaskedRejectedValue() throws Exception {
        RegisterRequest request = new RegisterRequest("alice@crypto.local", "alice_01", "weak");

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

    @Test
    @DisplayName("POST /api/v1/auth/register with duplicate email returns 409 Conflict")
    void register_withDuplicateEmail_returns409() throws Exception {
        RegisterRequest request =
                new RegisterRequest("alice@crypto.local", "alice_01", "SecurePass123");

        when(authService.register(any(RegisterRequest.class)))
                .thenThrow(
                        new DuplicateResourceException(
                                ErrorCode.USER_ALREADY_EXISTS,
                                "User with this email already exists"));

        mockMvc.perform(
                        post("/api/v1/auth/register")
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
                        post("/api/v1/auth/register")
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
                        post("/api/v1/auth/register")
                                .header(
                                        HeaderConstants.TRACEPARENT,
                                        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.traceId").value("4bf92f3577b34da6a3ce929d0e0e4736"));
    }
}
