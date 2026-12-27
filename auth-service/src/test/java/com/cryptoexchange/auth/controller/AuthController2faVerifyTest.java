package com.cryptoexchange.auth.controller;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.auth.config.SecurityConfig;
import com.cryptoexchange.auth.domain.UserRole;
import com.cryptoexchange.auth.dto.TwoFactorVerifyRequest;
import com.cryptoexchange.auth.dto.TwoFactorVerifyResponse;
import com.cryptoexchange.auth.exception.GlobalExceptionHandler;
import com.cryptoexchange.auth.security.Http401AuthenticationEntryPoint;
import com.cryptoexchange.auth.security.Http403AccessDeniedHandler;
import com.cryptoexchange.auth.security.JwtClaims;
import com.cryptoexchange.auth.security.JwtTokenProvider;
import com.cryptoexchange.auth.service.AuthService;
import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.BusinessException;
import com.cryptoexchange.common.exception.DuplicateResourceException;
import com.cryptoexchange.common.exception.ResourceNotFoundException;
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
@DisplayName("AuthController.verify2fa Unit Tests")
class AuthController2faVerifyTest {

    @Autowired private MockMvc mockMvc;

    @MockBean private AuthService authService;
    @MockBean private JwtTokenProvider jwtTokenProvider;

    @Test
    @DisplayName(
            "POST /2fa/verify with trusted X-User-Id header returns 200 and TwoFactorVerifyResponse")
    void verify2fa_WithTrustedXUserId_Returns200() throws Exception {
        UUID userId = UUID.randomUUID();
        Instant verifiedAt = Instant.parse("2026-12-08T10:00:00Z");
        when(authService.verify2fa(eq(userId), eq(new TwoFactorVerifyRequest("123456"))))
                .thenReturn(new TwoFactorVerifyResponse(true, verifiedAt));

        mockMvc.perform(
                        post("/2fa/verify")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .header(HeaderConstants.X_USER_ROLE, UserRole.ROLE_USER.name())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"totpCode\":\"123456\"}")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(true))
                .andExpect(jsonPath("$.data.verifiedAt").value("2026-12-08T10:00:00Z"));
    }

    @Test
    @DisplayName(
            "POST /api/v1/auth/2fa/verify with Bearer token fallback returns 200 and TwoFactorVerifyResponse")
    void verify2fa_WithBearerToken_Returns200() throws Exception {
        UUID userId = UUID.randomUUID();
        String token = "valid-mock-access-token";
        Instant verifiedAt = Instant.parse("2026-12-08T10:00:00Z");
        JwtClaims claims =
                new JwtClaims(
                        userId, UserRole.ROLE_USER, "token-id", Instant.now().plusSeconds(900));

        when(jwtTokenProvider.parseAndValidateAccessToken(token)).thenReturn(claims);
        when(authService.verify2fa(eq(userId), eq(new TwoFactorVerifyRequest("654321"))))
                .thenReturn(new TwoFactorVerifyResponse(true, verifiedAt));

        mockMvc.perform(
                        post("/api/v1/auth/2fa/verify")
                                .header("Authorization", "Bearer " + token)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"totpCode\":\"654321\"}")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(true))
                .andExpect(jsonPath("$.data.verifiedAt").value("2026-12-08T10:00:00Z"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "12345", "1234567", "12345a", "3K7P-9W2M"})
    @DisplayName("POST /2fa/verify with invalid totpCode format returns 400 Bad Request")
    void verify2fa_InvalidTotpFormat_Returns400(String invalidCode) throws Exception {
        UUID userId = UUID.randomUUID();

        mockMvc.perform(
                        post("/2fa/verify")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .header(HeaderConstants.X_USER_ROLE, UserRole.ROLE_USER.name())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"totpCode\":\"" + invalidCode + "\"}")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    @Test
    @DisplayName("POST /2fa/verify without authentication returns 401 Unauthorized")
    void verify2fa_WithoutAuthentication_Returns401() throws Exception {
        mockMvc.perform(
                        post("/2fa/verify")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"totpCode\":\"123456\"}")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("POST /2fa/verify returns 400 INVALID_2FA_CODE when TOTP code does not match")
    void verify2fa_InvalidCode_Returns400Invalid2faCode() throws Exception {
        UUID userId = UUID.randomUUID();
        when(authService.verify2fa(eq(userId), eq(new TwoFactorVerifyRequest("000000"))))
                .thenThrow(new BusinessException(ErrorCode.INVALID_2FA_CODE));

        mockMvc.perform(
                        post("/2fa/verify")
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
    @DisplayName("POST /2fa/verify returns 409 Conflict when 2FA is already enabled")
    void verify2fa_AlreadyEnabled_Returns409() throws Exception {
        UUID userId = UUID.randomUUID();
        when(authService.verify2fa(eq(userId), eq(new TwoFactorVerifyRequest("123456"))))
                .thenThrow(
                        new DuplicateResourceException(
                                ErrorCode.DUPLICATE_RESOURCE,
                                "Two-factor authentication is already enabled for this account"));

        mockMvc.perform(
                        post("/2fa/verify")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .header(HeaderConstants.X_USER_ROLE, UserRole.ROLE_USER.name())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"totpCode\":\"123456\"}")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.code").value("DUPLICATE_RESOURCE"));
    }

    @Test
    @DisplayName("POST /2fa/verify returns 404 Not Found when setup was not initiated")
    void verify2fa_NotFound_Returns404() throws Exception {
        UUID userId = UUID.randomUUID();
        when(authService.verify2fa(eq(userId), eq(new TwoFactorVerifyRequest("123456"))))
                .thenThrow(
                        new ResourceNotFoundException(
                                ErrorCode.RESOURCE_NOT_FOUND,
                                "Two-factor authentication setup not found for this account"));

        mockMvc.perform(
                        post("/2fa/verify")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .header(HeaderConstants.X_USER_ROLE, UserRole.ROLE_USER.name())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"totpCode\":\"123456\"}")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }
}
