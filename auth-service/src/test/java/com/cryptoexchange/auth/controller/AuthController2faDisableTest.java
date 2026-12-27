package com.cryptoexchange.auth.controller;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.auth.config.SecurityConfig;
import com.cryptoexchange.auth.domain.UserRole;
import com.cryptoexchange.auth.dto.TwoFactorDisableRequest;
import com.cryptoexchange.auth.dto.TwoFactorDisableResponse;
import com.cryptoexchange.auth.exception.GlobalExceptionHandler;
import com.cryptoexchange.auth.security.Http401AuthenticationEntryPoint;
import com.cryptoexchange.auth.security.Http403AccessDeniedHandler;
import com.cryptoexchange.auth.security.JwtClaims;
import com.cryptoexchange.auth.security.JwtTokenProvider;
import com.cryptoexchange.auth.service.AuthService;
import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.BusinessException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
@DisplayName("AuthController.disable2fa Unit Tests")
class AuthController2faDisableTest {

    @Autowired private MockMvc mockMvc;

    @MockBean private AuthService authService;
    @MockBean private JwtTokenProvider jwtTokenProvider;

    @Test
    @DisplayName(
            "POST /2fa/disable with trusted X-User-Id header returns 200 and TwoFactorDisableResponse")
    void disable2fa_WithTrustedXUserId_Returns200() throws Exception {
        UUID userId = UUID.randomUUID();
        when(authService.disable2fa(eq(userId), eq(new TwoFactorDisableRequest("123456"))))
                .thenReturn(new TwoFactorDisableResponse(false));

        mockMvc.perform(
                        post("/2fa/disable")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .header(HeaderConstants.X_USER_ROLE, UserRole.ROLE_USER.name())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"totpCode\":\"123456\"}")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(false));
    }

    @Test
    @DisplayName(
            "POST /api/v1/auth/2fa/disable with Bearer token fallback returns 200 and TwoFactorDisableResponse")
    void disable2fa_WithBearerToken_Returns200() throws Exception {
        UUID userId = UUID.randomUUID();
        String token = "valid-mock-access-token";
        JwtClaims claims =
                new JwtClaims(
                        userId, UserRole.ROLE_USER, "token-id", Instant.now().plusSeconds(900));

        when(jwtTokenProvider.parseAndValidateAccessToken(token)).thenReturn(claims);
        when(authService.disable2fa(eq(userId), eq(new TwoFactorDisableRequest("654321"))))
                .thenReturn(new TwoFactorDisableResponse(false));

        mockMvc.perform(
                        post("/api/v1/auth/2fa/disable")
                                .header("Authorization", "Bearer " + token)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"totpCode\":\"654321\"}")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(false));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "12345", "1234567", "12345a", "3K7P-9W2M"})
    @DisplayName(
            "POST /2fa/disable with invalid totpCode format returns 400 and masks rejectedValue")
    void disable2fa_InvalidTotpFormat_Returns400AndMasksCode(String invalidCode) throws Exception {
        UUID userId = UUID.randomUUID();

        mockMvc.perform(
                        post("/2fa/disable")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .header(HeaderConstants.X_USER_ROLE, UserRole.ROLE_USER.name())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"totpCode\":\"" + invalidCode + "\"}")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.errors[0].rejectedValue").value("[PROTECTED]"));
    }

    @Test
    @DisplayName("POST /2fa/disable without authentication returns 401 Unauthorized")
    void disable2fa_WithoutAuthentication_Returns401() throws Exception {
        mockMvc.perform(
                        post("/2fa/disable")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"totpCode\":\"123456\"}")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("POST /2fa/disable returns 400 INVALID_2FA_CODE when TOTP code is invalid")
    void disable2fa_InvalidCode_Returns400Invalid2faCode() throws Exception {
        UUID userId = UUID.randomUUID();
        when(authService.disable2fa(eq(userId), eq(new TwoFactorDisableRequest("000000"))))
                .thenThrow(new BusinessException(ErrorCode.INVALID_2FA_CODE));

        mockMvc.perform(
                        post("/2fa/disable")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .header(HeaderConstants.X_USER_ROLE, UserRole.ROLE_USER.name())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"totpCode\":\"000000\"}")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_2FA_CODE"));
    }

    @Test
    @DisplayName("POST /2fa/disable returns 400 TWO_FACTOR_NOT_ENABLED when 2FA is not enabled")
    void disable2fa_NotEnabled_Returns400TwoFactorNotEnabled() throws Exception {
        UUID userId = UUID.randomUUID();
        when(authService.disable2fa(eq(userId), eq(new TwoFactorDisableRequest("123456"))))
                .thenThrow(new BusinessException(ErrorCode.TWO_FACTOR_NOT_ENABLED));

        mockMvc.perform(
                        post("/2fa/disable")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .header(HeaderConstants.X_USER_ROLE, UserRole.ROLE_USER.name())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"totpCode\":\"123456\"}")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("TWO_FACTOR_NOT_ENABLED"));
    }
}
