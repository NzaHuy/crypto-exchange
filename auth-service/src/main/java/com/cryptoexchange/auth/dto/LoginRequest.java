package com.cryptoexchange.auth.dto;

import com.cryptoexchange.auth.validation.Utf8ByteSize;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Locale;

/**
 * Payload for authentication and token issuance.
 *
 * @param email user login email address
 * @param password plaintext credential
 */
public record LoginRequest(
        @NotBlank(message = "Email is required")
                @Email(message = "Invalid email format")
                @Size(max = 255, message = "Email cannot exceed 255 characters")
                String email,
        @NotBlank(message = "Password is required")
                @Size(max = 72, message = "Password must not exceed 72 characters")
                @Utf8ByteSize(
                        max = 72,
                        message = "Password must not exceed 72 bytes in UTF-8 encoding")
                String password) {

    /** Compact constructor ensuring email is lowercased and trimmed before validation. */
    public LoginRequest {
        email = (email != null) ? email.trim().toLowerCase(Locale.ROOT) : null;
    }

    /**
     * Sanitized string representation masking sensitive plaintext password to prevent log leaks.
     */
    @Override
    public String toString() {
        return "LoginRequest[email=" + email + ", password=[PROTECTED]]";
    }
}
