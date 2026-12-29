package com.cryptoexchange.auth.controller;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.auth.config.SecurityConfig;
import com.cryptoexchange.auth.domain.UserRole;
import com.cryptoexchange.auth.dto.TwoFactorSetupResponse;
import com.cryptoexchange.auth.exception.GlobalExceptionHandler;
import com.cryptoexchange.auth.security.Http401AuthenticationEntryPoint;
import com.cryptoexchange.auth.security.Http403AccessDeniedHandler;
import com.cryptoexchange.auth.security.JwtClaims;
import com.cryptoexchange.auth.security.JwtTokenProvider;
import com.cryptoexchange.auth.service.AuthService;
import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.DuplicateResourceException;
import java.time.Instant;
import java.util.List;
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
@DisplayName("AuthController.setup2fa Unit Tests")
class AuthController2faSetupTest {

    @Autowired private MockMvc mockMvc;

    @MockBean private AuthService authService;
    @MockBean private JwtTokenProvider jwtTokenProvider;

    private static final String SECRET = "JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP";
    private static final String QR_URI =
            "otpauth://totp/CryptoExchange:alice%40crypto.local?secret=JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP&issuer=CryptoExchange&algorithm=SHA1&digits=6&period=30";
    private static final List<String> BACKUP_CODES =
            List.of(
                    "3K7P-9W2M",
                    "5X8Q-1Z4Y",
                    "7N9R-2A6B",
                    "4C8D-9E1F",
                    "6G2H-3J5K",
                    "8L4M-5P7Q",
                    "9R1S-2T4U",
                    "2V6W-7X9Y",
                    "3Z5A-6B8C",
                    "4D7E-8F1G");

    @Test
    @DisplayName(
            "POST /2fa/setup with trusted X-User-Id header returns 200 and TwoFactorSetupResponse")
    void setup2fa_WithTrustedXUserId_Returns200AndSetupResponse() throws Exception {
        UUID userId = UUID.randomUUID();
        TwoFactorSetupResponse response = new TwoFactorSetupResponse(SECRET, QR_URI, BACKUP_CODES);
        when(authService.setup2fa(eq(userId))).thenReturn(response);

        mockMvc.perform(
                        post("/2fa/setup")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .header(HeaderConstants.X_USER_ROLE, UserRole.ROLE_USER.name())
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.secret").value(SECRET))
                .andExpect(jsonPath("$.data.qrCodeUri").value(QR_URI))
                .andExpect(jsonPath("$.data.backupCodes").isArray())
                .andExpect(jsonPath("$.data.backupCodes.length()").value(10))
                .andExpect(jsonPath("$.data.backupCodes[0]").value("3K7P-9W2M"));
    }

    @Test
    @DisplayName(
            "POST /api/v1/auth/2fa/setup with Bearer token fallback returns 200 and TwoFactorSetupResponse")
    void setup2fa_WithBearerToken_Returns200AndSetupResponse() throws Exception {
        UUID userId = UUID.randomUUID();
        String token = "valid-mock-access-token";
        JwtClaims claims =
                new JwtClaims(
                        userId, UserRole.ROLE_USER, "token-id", Instant.now().plusSeconds(900));

        when(jwtTokenProvider.parseAndValidateAccessToken(token)).thenReturn(claims);
        TwoFactorSetupResponse response = new TwoFactorSetupResponse(SECRET, QR_URI, BACKUP_CODES);
        when(authService.setup2fa(eq(userId))).thenReturn(response);

        mockMvc.perform(
                        post("/api/v1/auth/2fa/setup")
                                .header("Authorization", "Bearer " + token)
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.secret").value(SECRET))
                .andExpect(jsonPath("$.data.qrCodeUri").value(QR_URI))
                .andExpect(jsonPath("$.data.backupCodes.length()").value(10));
    }

    @Test
    @DisplayName("POST /2fa/setup without authentication returns 401 Unauthorized")
    void setup2fa_WithoutAuthentication_Returns401() throws Exception {
        mockMvc.perform(post("/2fa/setup").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("POST /2fa/setup returns 409 Conflict when 2FA is already active")
    void setup2fa_AlreadyActive_Returns409() throws Exception {
        UUID userId = UUID.randomUUID();
        when(authService.setup2fa(eq(userId)))
                .thenThrow(
                        new DuplicateResourceException(
                                ErrorCode.DUPLICATE_RESOURCE,
                                "Two-factor authentication is already enabled for this account"));

        mockMvc.perform(
                        post("/2fa/setup")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.code").value("DUPLICATE_RESOURCE"))
                .andExpect(
                        jsonPath("$.message")
                                .value(
                                        "Two-factor authentication is already enabled for this account"));
    }
}
