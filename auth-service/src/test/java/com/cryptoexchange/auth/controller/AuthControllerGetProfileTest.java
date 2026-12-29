package com.cryptoexchange.auth.controller;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.auth.config.SecurityConfig;
import com.cryptoexchange.auth.domain.UserRole;
import com.cryptoexchange.auth.dto.UserProfileResponse;
import com.cryptoexchange.auth.exception.GlobalExceptionHandler;
import com.cryptoexchange.auth.security.ExpiredTokenException;
import com.cryptoexchange.auth.security.Http401AuthenticationEntryPoint;
import com.cryptoexchange.auth.security.Http403AccessDeniedHandler;
import com.cryptoexchange.auth.security.JwtClaims;
import com.cryptoexchange.auth.security.JwtTokenProvider;
import com.cryptoexchange.auth.service.AuthService;
import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.UnauthorizedException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = AuthController.class)
@Import({
    SecurityConfig.class,
    GlobalExceptionHandler.class,
    Http401AuthenticationEntryPoint.class,
    Http403AccessDeniedHandler.class
})
class AuthControllerGetProfileTest {

    @Autowired private MockMvc mockMvc;

    @MockBean private AuthService authService;
    @MockBean private JwtTokenProvider jwtTokenProvider;

    @Test
    @DisplayName("GET /me with trusted X-User-Id header returns 200 and UserProfileResponse")
    void getProfile_withValidGatewayXUserIdHeader_returns200AndProfile() throws Exception {
        UUID userId = UUID.randomUUID();
        Instant now = Instant.now();
        UserProfileResponse profile =
                new UserProfileResponse(
                        userId,
                        "alice@crypto.local",
                        "alice_trader",
                        "Alice In Crypto",
                        UserRole.ROLE_USER,
                        true,
                        true,
                        now);

        when(authService.getProfile(userId)).thenReturn(profile);

        mockMvc.perform(
                        get("/me")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .header(HeaderConstants.X_USER_ROLE, "ROLE_USER"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(userId.toString()))
                .andExpect(jsonPath("$.data.email").value("alice@crypto.local"))
                .andExpect(jsonPath("$.data.username").value("alice_trader"))
                .andExpect(jsonPath("$.data.nickname").value("Alice In Crypto"))
                .andExpect(jsonPath("$.data.role").value("ROLE_USER"))
                .andExpect(jsonPath("$.data.emailVerified").value(true))
                .andExpect(jsonPath("$.data.twoFactorEnabled").value(true))
                .andExpect(jsonPath("$.data.password").doesNotExist())
                .andExpect(jsonPath("$.data.passwordHash").doesNotExist());
    }

    @Test
    @DisplayName("GET /api/v1/auth/me returns 200 for direct unrewritten internal requests")
    void getProfile_withFullApiPath_returns200AndProfile() throws Exception {
        UUID userId = UUID.randomUUID();
        UserProfileResponse profile =
                new UserProfileResponse(
                        userId,
                        "alice@crypto.local",
                        "alice_trader",
                        "Alice In Crypto",
                        UserRole.ROLE_USER,
                        true,
                        true,
                        Instant.now());

        when(authService.getProfile(userId)).thenReturn(profile);

        mockMvc.perform(
                        get("/api/v1/auth/me")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .header(HeaderConstants.X_USER_ROLE, "ROLE_USER"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(userId.toString()))
                .andExpect(jsonPath("$.data.email").value("alice@crypto.local"));
    }

    @Test
    @DisplayName("GET /me with direct Bearer token fallback returns 200 and UserProfileResponse")
    void getProfile_withValidBearerToken_returns200AndProfile() throws Exception {
        UUID userId = UUID.randomUUID();
        Instant now = Instant.now();
        UserProfileResponse profile =
                new UserProfileResponse(
                        userId,
                        "bob@crypto.local",
                        "bob_trader",
                        null,
                        UserRole.ROLE_ADMIN,
                        false,
                        false,
                        now);

        when(jwtTokenProvider.parseAndValidateAccessToken("mock.valid.token"))
                .thenReturn(
                        new JwtClaims(
                                userId,
                                UserRole.ROLE_ADMIN,
                                "jti-123",
                                Instant.now().plusSeconds(900)));
        when(authService.getProfile(userId)).thenReturn(profile);

        mockMvc.perform(get("/me").header(HeaderConstants.AUTHORIZATION, "Bearer mock.valid.token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(userId.toString()))
                .andExpect(jsonPath("$.data.email").value("bob@crypto.local"))
                .andExpect(jsonPath("$.data.username").value("bob_trader"))
                .andExpect(jsonPath("$.data.nickname").value(nullValue()))
                .andExpect(jsonPath("$.data.role").value("ROLE_ADMIN"))
                .andExpect(jsonPath("$.data.twoFactorEnabled").value(false));
    }

    @Test
    @DisplayName("GET /me without credentials returns 401 UNAUTHORIZED")
    void getProfile_withoutCredentials_returns401Unauthorized() throws Exception {
        mockMvc.perform(get("/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                .andExpect(
                        jsonPath("$.message")
                                .value("Authentication required or invalid credentials"));
    }

    @Test
    @DisplayName("GET /me with malformed X-User-Id returns 401 TOKEN_INVALID")
    void getProfile_withMalformedXUserId_returns401TokenInvalid() throws Exception {
        mockMvc.perform(get("/me").header(HeaderConstants.X_USER_ID, "invalid-uuid-format"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("TOKEN_INVALID"));
    }

    @Test
    @DisplayName("GET /me with expired Bearer token returns 401 TOKEN_EXPIRED")
    void getProfile_withExpiredBearerToken_returns401TokenExpired() throws Exception {
        when(jwtTokenProvider.parseAndValidateAccessToken("expired.token"))
                .thenThrow(new ExpiredTokenException("Access token expired"));

        mockMvc.perform(get("/me").header(HeaderConstants.AUTHORIZATION, "Bearer expired.token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("TOKEN_EXPIRED"));
    }

    @Test
    @DisplayName("GET /me when user is inactive or not found in database returns 401 UNAUTHORIZED")
    void getProfile_whenUserInactiveOrNotFound_returns401Unauthorized() throws Exception {
        UUID userId = UUID.randomUUID();
        when(authService.getProfile(any(UUID.class)))
                .thenThrow(
                        new UnauthorizedException(
                                ErrorCode.UNAUTHORIZED, "User account not found or inactive"));

        mockMvc.perform(get("/me").header(HeaderConstants.X_USER_ID, userId.toString()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.message").value("User account not found or inactive"));
    }

    @Test
    @DisplayName("GET /me explicitly serializes nickname as null when user has not set a nickname")
    void getProfile_serializesNicknameExplicitlyEvenWhenNull() throws Exception {
        UUID userId = UUID.randomUUID();
        UserProfileResponse profile =
                new UserProfileResponse(
                        userId,
                        "charlie@crypto.local",
                        "charlie",
                        null,
                        UserRole.ROLE_USER,
                        true,
                        false,
                        Instant.now());

        when(authService.getProfile(userId)).thenReturn(profile);

        mockMvc.perform(get("/me").header(HeaderConstants.X_USER_ID, userId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value(nullValue()));
    }
}
