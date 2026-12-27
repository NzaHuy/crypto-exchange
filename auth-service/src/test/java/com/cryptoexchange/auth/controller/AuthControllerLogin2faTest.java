package com.cryptoexchange.auth.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.auth.config.SecurityConfig;
import com.cryptoexchange.auth.dto.Login2faRequest;
import com.cryptoexchange.auth.dto.LoginRequest;
import com.cryptoexchange.auth.dto.LoginResponse;
import com.cryptoexchange.auth.dto.TwoFactorChallengeResponse;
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
class AuthControllerLogin2faTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;

    @MockBean private AuthService authService;
    @MockBean private JwtTokenProvider jwtTokenProvider;

    @Test
    @DisplayName("POST /login for 2FA-enabled user returns 200 with requires2FA and tempToken")
    void login_when2faEnabled_returnsChallenge() throws Exception {
        LoginRequest request = new LoginRequest("alice@crypto.local", "SecurePass123");
        when(authService.login(any(LoginRequest.class), any(), any()))
                .thenReturn(new TwoFactorChallengeResponse(true, "mock.temp.2fa.jwt"));

        mockMvc.perform(
                        post("/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.requires2FA").value(true))
                .andExpect(jsonPath("$.data.tempToken").value("mock.temp.2fa.jwt"))
                .andExpect(jsonPath("$.data.accessToken").doesNotExist());
    }

    @Test
    @DisplayName("POST /api/v1/auth/login/2fa with valid TOTP returns 200 and full tokens")
    void login2fa_withValidTotp_returnsTokens() throws Exception {
        Login2faRequest request = new Login2faRequest("mock.temp.2fa.jwt", "123456", null);
        LoginResponse response = new LoginResponse("access.jwt", "refresh.opaque", 900L);
        when(authService.login2fa(eq(request), any(), any())).thenReturn(response);

        mockMvc.perform(
                        post("/api/v1/auth/login/2fa")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").value("access.jwt"))
                .andExpect(jsonPath("$.data.refreshToken").value("refresh.opaque"))
                .andExpect(jsonPath("$.data.expiresIn").value(900));
    }

    @Test
    @DisplayName("POST /login/2fa with valid backupCode returns 200 and full tokens")
    void login2fa_withValidBackupCode_returnsTokens() throws Exception {
        Login2faRequest request = new Login2faRequest("mock.temp.2fa.jwt", null, "3K7P-9W2M");
        LoginResponse response = new LoginResponse("access.jwt", "refresh.opaque", 900L);
        when(authService.login2fa(eq(request), any(), any())).thenReturn(response);

        mockMvc.perform(
                        post("/login/2fa")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").value("access.jwt"));
    }

    @Test
    @DisplayName("POST /login/2fa masks sensitive credentials in validation error payloads")
    void login2fa_withInvalidTotpFormat_masksRejectedValue() throws Exception {
        String rawJson = "{\"tempToken\": \"secret-temp-jwt\", \"totpCode\": \"12345a\"}";

        mockMvc.perform(post("/login/2fa").contentType(MediaType.APPLICATION_JSON).content(rawJson))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("totpCode"))
                .andExpect(jsonPath("$.errors[0].rejectedValue").value("[PROTECTED]"));
    }

    @Test
    @DisplayName("POST /login/2fa rejects payload with both totpCode and backupCode")
    void login2fa_withBothCodes_returns400() throws Exception {
        String rawJson =
                "{\"tempToken\": \"secret-temp-jwt\", \"totpCode\": \"123456\", \"backupCode\": \"3K7P-9W2M\"}";

        mockMvc.perform(post("/login/2fa").contentType(MediaType.APPLICATION_JSON).content(rawJson))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("POST /login/2fa returns 401 when AuthService throws UnauthorizedException")
    void login2fa_whenUnauthorized_returns401() throws Exception {
        Login2faRequest request = new Login2faRequest("bad.temp.jwt", "123456", null);
        when(authService.login2fa(any(), any(), any()))
                .thenThrow(new UnauthorizedException(ErrorCode.UNAUTHORIZED, "Invalid 2FA"));

        mockMvc.perform(
                        post("/login/2fa")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }
}
