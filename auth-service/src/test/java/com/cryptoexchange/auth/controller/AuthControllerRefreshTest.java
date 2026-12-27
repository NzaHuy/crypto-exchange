package com.cryptoexchange.auth.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.auth.config.SecurityConfig;
import com.cryptoexchange.auth.dto.LoginResponse;
import com.cryptoexchange.auth.dto.RefreshTokenRequest;
import com.cryptoexchange.auth.exception.GlobalExceptionHandler;
import com.cryptoexchange.auth.security.Http401AuthenticationEntryPoint;
import com.cryptoexchange.auth.security.Http403AccessDeniedHandler;
import com.cryptoexchange.auth.security.JwtTokenProvider;
import com.cryptoexchange.auth.service.AuthService;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.UnauthorizedException;
import com.fasterxml.jackson.databind.ObjectMapper;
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
class AuthControllerRefreshTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;

    @MockBean private AuthService authService;
    @MockBean private JwtTokenProvider jwtTokenProvider;

    @Test
    @DisplayName("POST /refresh returns 200 OK with LoginResponse data envelope")
    void refresh_withValidPayload_returns200() throws Exception {
        String rawToken = "mock-sample-refresh-token-value";
        RefreshTokenRequest request = new RefreshTokenRequest(rawToken);
        LoginResponse response = new LoginResponse("new-access-token", "new-refresh-token", 900L);

        when(authService.refreshToken(any(RefreshTokenRequest.class), any(), any()))
                .thenReturn(response);

        mockMvc.perform(
                        post("/refresh")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request))
                                .header("User-Agent", "JUnit5-Test-Client")
                                .header("X-Forwarded-For", "203.0.113.195, 10.0.0.1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").value("new-access-token"))
                .andExpect(jsonPath("$.data.refreshToken").value("new-refresh-token"))
                .andExpect(jsonPath("$.data.expiresIn").value(900));

        verify(authService)
                .refreshToken(eq(request), eq("203.0.113.195"), eq("JUnit5-Test-Client"));
    }

    @Test
    @DisplayName("POST /api/v1/auth/refresh routes successfully and returns 200 OK")
    void refresh_withDualPath_returns200() throws Exception {
        RefreshTokenRequest request = new RefreshTokenRequest("valid-token-string");
        LoginResponse response = new LoginResponse("access-token-1", "refresh-token-1", 900L);

        when(authService.refreshToken(any(RefreshTokenRequest.class), any(), any()))
                .thenReturn(response);

        mockMvc.perform(
                        post("/api/v1/auth/refresh")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").value("access-token-1"));
    }

    @Test
    @DisplayName("POST /refresh returns 400 Bad Request when refreshToken is blank")
    void refresh_withBlankToken_returns400() throws Exception {
        String jsonPayload = "{\"refreshToken\":\"   \"}";

        mockMvc.perform(
                        post("/refresh")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(jsonPayload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value(ErrorCode.INVALID_INPUT.name()));
    }

    @Test
    @DisplayName("POST /refresh returns 400 Bad Request when refreshToken exceeds 255 characters")
    void refresh_withOversizedToken_returns400() throws Exception {
        String jsonPayload = "{\"refreshToken\":\"" + "A".repeat(256) + "\"}";

        mockMvc.perform(
                        post("/refresh")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(jsonPayload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value(ErrorCode.INVALID_INPUT.name()));
    }

    @Test
    @DisplayName(
            "POST /refresh returns 401 Unauthorized when authService throws UnauthorizedException")
    void refresh_whenUnauthorized_returns401() throws Exception {
        RefreshTokenRequest request = new RefreshTokenRequest("revoked-or-invalid-token");

        when(authService.refreshToken(any(RefreshTokenRequest.class), any(), any()))
                .thenThrow(
                        new UnauthorizedException(
                                ErrorCode.UNAUTHORIZED, "Invalid or expired refresh token"));

        mockMvc.perform(
                        post("/refresh")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value(ErrorCode.UNAUTHORIZED.name()))
                .andExpect(jsonPath("$.message").value("Invalid or expired refresh token"));
    }
}
