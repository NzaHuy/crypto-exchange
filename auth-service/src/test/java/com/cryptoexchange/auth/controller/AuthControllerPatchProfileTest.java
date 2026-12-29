package com.cryptoexchange.auth.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.auth.config.SecurityConfig;
import com.cryptoexchange.auth.domain.UserRole;
import com.cryptoexchange.auth.dto.UpdateProfileRequest;
import com.cryptoexchange.auth.dto.UserProfileResponse;
import com.cryptoexchange.auth.exception.GlobalExceptionHandler;
import com.cryptoexchange.auth.security.Http401AuthenticationEntryPoint;
import com.cryptoexchange.auth.security.Http403AccessDeniedHandler;
import com.cryptoexchange.auth.security.JwtClaims;
import com.cryptoexchange.auth.security.JwtTokenProvider;
import com.cryptoexchange.auth.service.AuthService;
import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.enums.ErrorCode;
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
class AuthControllerPatchProfileTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;

    @MockBean private AuthService authService;
    @MockBean private JwtTokenProvider jwtTokenProvider;

    @Test
    @DisplayName(
            "PATCH /me with trusted X-User-Id header returns 200 and updated UserProfileResponse")
    void patchProfile_withValidGatewayXUserIdHeader_returns200AndProfile() throws Exception {
        UUID userId = UUID.randomUUID();
        Instant now = Instant.now();
        UpdateProfileRequest request = new UpdateProfileRequest("Alice In Crypto");
        UserProfileResponse updatedProfile =
                new UserProfileResponse(
                        userId,
                        "alice@crypto.local",
                        "alice_trader",
                        "Alice In Crypto",
                        UserRole.ROLE_USER,
                        true,
                        true,
                        now);

        when(authService.updateProfile(eq(userId), eq(request))).thenReturn(updatedProfile);

        mockMvc.perform(
                        patch("/me")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .header(HeaderConstants.X_USER_ROLE, "ROLE_USER")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(userId.toString()))
                .andExpect(jsonPath("$.data.email").value("alice@crypto.local"))
                .andExpect(jsonPath("$.data.username").value("alice_trader"))
                .andExpect(jsonPath("$.data.nickname").value("Alice In Crypto"))
                .andExpect(jsonPath("$.data.role").value("ROLE_USER"))
                .andExpect(jsonPath("$.data.twoFactorEnabled").value(true));
    }

    @Test
    @DisplayName("PATCH /api/v1/auth/me returns 200 for direct unrewritten internal requests")
    void patchProfile_withFullApiPath_returns200AndProfile() throws Exception {
        UUID userId = UUID.randomUUID();
        UpdateProfileRequest request = new UpdateProfileRequest("Alice Direct");
        UserProfileResponse updatedProfile =
                new UserProfileResponse(
                        userId,
                        "alice@crypto.local",
                        "alice_trader",
                        "Alice Direct",
                        UserRole.ROLE_USER,
                        true,
                        false,
                        Instant.now());

        when(authService.updateProfile(eq(userId), eq(request))).thenReturn(updatedProfile);

        mockMvc.perform(
                        patch("/api/v1/auth/me")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .header(HeaderConstants.X_USER_ROLE, "ROLE_USER")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(userId.toString()))
                .andExpect(jsonPath("$.data.nickname").value("Alice Direct"));
    }

    @Test
    @DisplayName(
            "PATCH /me with direct Bearer token fallback returns 200 and updated UserProfileResponse")
    void patchProfile_withValidBearerToken_returns200AndProfile() throws Exception {
        UUID userId = UUID.randomUUID();
        Instant now = Instant.now();
        UpdateProfileRequest request = new UpdateProfileRequest("Bob HODL");
        UserProfileResponse updatedProfile =
                new UserProfileResponse(
                        userId,
                        "bob@crypto.local",
                        "bob_trader",
                        "Bob HODL",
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
        when(authService.updateProfile(eq(userId), eq(request))).thenReturn(updatedProfile);

        mockMvc.perform(
                        patch("/me")
                                .header(HeaderConstants.AUTHORIZATION, "Bearer mock.valid.token")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(userId.toString()))
                .andExpect(jsonPath("$.data.nickname").value("Bob HODL"));
    }

    @Test
    @DisplayName("PATCH /me with invalid payload containing XSS tags returns 400 INVALID_INPUT")
    void patchProfile_withInvalidPayload_returns400InvalidInput() throws Exception {
        UUID userId = UUID.randomUUID();

        mockMvc.perform(
                        patch("/me")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"nickname\":\"<script>alert(1)</script>\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.message").value("Validation failed"));
    }

    @Test
    @DisplayName("PATCH /me with empty JSON body returns 400 INVALID_INPUT")
    void patchProfile_withEmptyBody_returns400InvalidInput() throws Exception {
        UUID userId = UUID.randomUUID();

        mockMvc.perform(
                        patch("/me")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    @Test
    @DisplayName("PATCH /me without credentials returns 401 UNAUTHORIZED")
    void patchProfile_withoutCredentials_returns401Unauthorized() throws Exception {
        UpdateProfileRequest request = new UpdateProfileRequest("ValidNick");

        mockMvc.perform(
                        patch("/me")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("PATCH /me when user is inactive or not found returns 401 UNAUTHORIZED")
    void patchProfile_whenUserInactiveOrNotFound_returns401Unauthorized() throws Exception {
        UUID userId = UUID.randomUUID();
        UpdateProfileRequest request = new UpdateProfileRequest("ValidNick");

        when(authService.updateProfile(any(UUID.class), any(UpdateProfileRequest.class)))
                .thenThrow(
                        new UnauthorizedException(
                                ErrorCode.UNAUTHORIZED, "User account not found or inactive"));

        mockMvc.perform(
                        patch("/me")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.message").value("User account not found or inactive"));
    }
}
