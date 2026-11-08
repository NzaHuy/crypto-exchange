package com.cryptoexchange.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Payload for user session termination and refresh token revocation.
 *
 * @param refreshToken opaque refresh token string to be invalidated
 */
public record LogoutRequest(
        @NotBlank(message = "Refresh token must not be blank")
                @Size(max = 255, message = "Refresh token must not exceed 255 characters")
                String refreshToken) {

    /** Compact constructor trimming raw token input before validation. */
    public LogoutRequest {
        refreshToken = (refreshToken != null) ? refreshToken.trim() : null;
    }

    /** Sanitized string representation masking sensitive token credentials to prevent log leaks. */
    @Override
    public String toString() {
        return "LogoutRequest[refreshToken=[PROTECTED]]";
    }
}
