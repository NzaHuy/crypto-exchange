package com.cryptoexchange.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Payload for refresh token renewal and rotation.
 *
 * @param refreshToken opaque refresh token string
 */
public record RefreshTokenRequest(
        @NotBlank(message = "Refresh token must not be blank")
                @Size(max = 255, message = "Refresh token must not exceed 255 characters")
                String refreshToken) {

    /** Compact constructor trimming raw token input before validation. */
    public RefreshTokenRequest {
        refreshToken = (refreshToken != null) ? refreshToken.trim() : null;
    }

    /** Sanitized string representation masking sensitive token credentials to prevent log leaks. */
    @Override
    public String toString() {
        return "RefreshTokenRequest[refreshToken=[PROTECTED]]";
    }
}
