package com.cryptoexchange.auth.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.auth.config.SecurityConfig;
import com.cryptoexchange.auth.dto.LogoutRequest;
import com.cryptoexchange.auth.exception.GlobalExceptionHandler;
import com.cryptoexchange.auth.security.Http401AuthenticationEntryPoint;
import com.cryptoexchange.auth.security.Http403AccessDeniedHandler;
import com.cryptoexchange.auth.security.JwtTokenProvider;
import com.cryptoexchange.auth.service.AuthService;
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
class AuthControllerLogoutTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;

    @MockBean private AuthService authService;
    @MockBean private JwtTokenProvider jwtTokenProvider;

    @Test
    @DisplayName("POST /logout with valid payload returns HTTP 204 No Content")
    void logout_withValidPayload_returns204NoContent() throws Exception {
        LogoutRequest request = new LogoutRequest("valid-refresh-token-xyz");
        doNothing().when(authService).logout(any(LogoutRequest.class));

        mockMvc.perform(
                        post("/logout")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isNoContent());

        verify(authService).logout(new LogoutRequest("valid-refresh-token-xyz"));
    }

    @Test
    @DisplayName("POST /api/v1/auth/logout with valid payload returns HTTP 204 No Content")
    void logout_withPrefixedPath_returns204NoContent() throws Exception {
        LogoutRequest request = new LogoutRequest("valid-refresh-token-prefixed");
        doNothing().when(authService).logout(any(LogoutRequest.class));

        mockMvc.perform(
                        post("/api/v1/auth/logout")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isNoContent());

        verify(authService).logout(new LogoutRequest("valid-refresh-token-prefixed"));
    }

    @Test
    @DisplayName("POST /logout with blank refreshToken returns HTTP 400 Bad Request")
    void logout_withBlankRefreshToken_returns400BadRequest() throws Exception {
        String invalidJson = "{\"refreshToken\": \"\"}";

        mockMvc.perform(
                        post("/logout")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(invalidJson))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    @Test
    @DisplayName("POST /logout with null body returns HTTP 400 Bad Request")
    void logout_withNullBody_returns400BadRequest() throws Exception {
        mockMvc.perform(post("/logout").contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest());
    }
}
