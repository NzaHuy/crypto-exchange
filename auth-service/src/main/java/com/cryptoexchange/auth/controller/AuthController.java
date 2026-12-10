package com.cryptoexchange.auth.controller;

import com.cryptoexchange.auth.dto.Login2faRequest;
import com.cryptoexchange.auth.dto.LoginRequest;
import com.cryptoexchange.auth.dto.LoginResponse;
import com.cryptoexchange.auth.dto.LoginResult;
import com.cryptoexchange.auth.dto.LogoutRequest;
import com.cryptoexchange.auth.dto.RefreshTokenRequest;
import com.cryptoexchange.auth.dto.RegisterRequest;
import com.cryptoexchange.auth.dto.RegisterResponse;
import com.cryptoexchange.auth.dto.TwoFactorDisableRequest;
import com.cryptoexchange.auth.dto.TwoFactorDisableResponse;
import com.cryptoexchange.auth.dto.TwoFactorSetupResponse;
import com.cryptoexchange.auth.dto.TwoFactorVerifyRequest;
import com.cryptoexchange.auth.dto.TwoFactorVerifyResponse;
import com.cryptoexchange.auth.dto.UpdateProfileRequest;
import com.cryptoexchange.auth.dto.UserProfileResponse;
import com.cryptoexchange.auth.dto.UserResponse;
import com.cryptoexchange.auth.service.AuthService;
import com.cryptoexchange.common.response.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** REST controller exposing authentication endpoints including user registration and login. */
@RestController
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    /**
     * Registers a new user account with validated credentials.
     *
     * @param request registration input payload
     * @return 201 Created with {data: {user}} wrapped in ApiResponse envelope
     */
    @PostMapping("/register")
    public ResponseEntity<ApiResponse<RegisterResponse>> register(
            @Valid @RequestBody RegisterRequest request) {
        UserResponse response = authService.register(request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(new RegisterResponse(response)));
    }

    /**
     * Authenticates user credentials and either issues RS256 tokens or returns a 2FA challenge.
     *
     * @param request login credentials payload
     * @param httpRequest HTTP servlet request for client IP and User-Agent extraction
     * @return 200 OK with token pair or {requires2FA: true, tempToken} wrapped in ApiResponse
     */
    @PostMapping("/login")
    public ResponseEntity<ApiResponse<LoginResult>> login(
            @Valid @RequestBody LoginRequest request, HttpServletRequest httpRequest) {
        String clientIp = resolveClientIp(httpRequest);
        String userAgent = httpRequest.getHeader("User-Agent");
        LoginResult response = authService.login(request, clientIp, userAgent);
        return ResponseEntity.ok(ApiResponse.ok(response));
    }

    /**
     * Completes a challenged 2FA login using a temporary 2FA token and a TOTP or backup code.
     *
     * @param request challenged login payload containing tempToken and totpCode or backupCode
     * @param httpRequest HTTP servlet request for client IP and User-Agent extraction
     * @return 200 OK with {data: {accessToken, refreshToken, expiresIn}} wrapped in ApiResponse
     */
    @PostMapping({"/login/2fa", "/api/v1/auth/login/2fa"})
    public ResponseEntity<ApiResponse<LoginResponse>> login2fa(
            @Valid @RequestBody Login2faRequest request, HttpServletRequest httpRequest) {
        String clientIp = resolveClientIp(httpRequest);
        String userAgent = httpRequest.getHeader("User-Agent");
        LoginResponse response = authService.login2fa(request, clientIp, userAgent);
        return ResponseEntity.ok(ApiResponse.ok(response));
    }

    /**
     * Retrieves sanitized profile and 2FA status for the authenticated user principal.
     *
     * @param userId authenticated user identity extracted from SecurityContext
     * @return 200 OK with UserProfileResponse wrapped in ApiResponse envelope
     */
    @GetMapping({"/me", "/api/v1/auth/me"})
    public ResponseEntity<ApiResponse<UserProfileResponse>> getProfile(
            @AuthenticationPrincipal UUID userId) {
        UserProfileResponse profile = authService.getProfile(userId);
        return ResponseEntity.ok(ApiResponse.ok(profile));
    }

    /**
     * Updates mutable profile attributes (nickname) for the authenticated user principal.
     *
     * @param userId authenticated user identity extracted from SecurityContext
     * @param request profile update request payload
     * @return 200 OK with updated UserProfileResponse wrapped in ApiResponse envelope
     */
    @PatchMapping({"/me", "/api/v1/auth/me"})
    public ResponseEntity<ApiResponse<UserProfileResponse>> updateProfile(
            @AuthenticationPrincipal UUID userId,
            @Valid @RequestBody UpdateProfileRequest request) {
        UserProfileResponse response = authService.updateProfile(userId, request);
        return ResponseEntity.ok(ApiResponse.ok(response));
    }

    /**
     * Generates a new two-factor authentication (TOTP) secret, QR URI, and 10 one-time backup codes
     * for the authenticated user principal.
     *
     * @param userId authenticated user identity extracted from SecurityContext
     * @return 200 OK with TwoFactorSetupResponse wrapped in ApiResponse envelope
     */
    @PostMapping({"/2fa/setup", "/api/v1/auth/2fa/setup"})
    public ResponseEntity<ApiResponse<TwoFactorSetupResponse>> setup2fa(
            @AuthenticationPrincipal UUID userId) {
        TwoFactorSetupResponse response = authService.setup2fa(userId);
        return ResponseEntity.ok(ApiResponse.ok(response));
    }

    /**
     * Verifies a 6-digit TOTP code to complete two-factor authentication enrollment.
     *
     * @param userId authenticated user identity extracted from SecurityContext
     * @param request verification payload containing the 6-digit TOTP code
     * @return 200 OK with TwoFactorVerifyResponse wrapped in ApiResponse envelope
     */
    @PostMapping({"/2fa/verify", "/api/v1/auth/2fa/verify"})
    public ResponseEntity<ApiResponse<TwoFactorVerifyResponse>> verify2fa(
            @AuthenticationPrincipal UUID userId,
            @Valid @RequestBody TwoFactorVerifyRequest request) {
        TwoFactorVerifyResponse response = authService.verify2fa(userId, request);
        return ResponseEntity.ok(ApiResponse.ok(response));
    }

    /**
     * Verifies a 6-digit TOTP code and disables two-factor authentication for the authenticated
     * user principal.
     *
     * @param userId authenticated user identity extracted from SecurityContext
     * @param request deactivation payload containing the 6-digit TOTP code
     * @return 200 OK with TwoFactorDisableResponse wrapped in ApiResponse envelope
     */
    @PostMapping({"/2fa/disable", "/api/v1/auth/2fa/disable"})
    public ResponseEntity<ApiResponse<TwoFactorDisableResponse>> disable2fa(
            @AuthenticationPrincipal UUID userId,
            @Valid @RequestBody TwoFactorDisableRequest request) {
        TwoFactorDisableResponse response = authService.disable2fa(userId, request);
        return ResponseEntity.ok(ApiResponse.ok(response));
    }

    /**
     * Renews session and rotates refresh token per RFC 6749 and OAuth 2.0 Security BCP.
     *
     * @param request refresh token payload
     * @param httpRequest HTTP servlet request for client IP and User-Agent extraction
     * @return 200 OK with {data: {accessToken, refreshToken, expiresIn}} wrapped in ApiResponse
     */
    @PostMapping({"/refresh", "/api/v1/auth/refresh"})
    public ResponseEntity<ApiResponse<LoginResponse>> refreshToken(
            @Valid @RequestBody RefreshTokenRequest request, HttpServletRequest httpRequest) {
        String clientIp = resolveClientIp(httpRequest);
        String userAgent = httpRequest.getHeader("User-Agent");
        LoginResponse response = authService.refreshToken(request, clientIp, userAgent);
        return ResponseEntity.ok(ApiResponse.ok(response));
    }

    /**
     * Terminates user session and revokes the submitted refresh token per RFC 7009.
     *
     * <p>Operates idempotently and returns HTTP 204 No Content without body.
     *
     * @param request logout payload containing the refresh token to revoke
     * @return 204 No Content
     */
    @PostMapping({"/logout", "/api/v1/auth/logout"})
    public ResponseEntity<Void> logout(@Valid @RequestBody LogoutRequest request) {
        authService.logout(request);
        return ResponseEntity.noContent().build();
    }

    private String resolveClientIp(HttpServletRequest request) {
        String xForwardedFor = request.getHeader("X-Forwarded-For");
        if (xForwardedFor != null && !xForwardedFor.isBlank()) {
            return xForwardedFor.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
