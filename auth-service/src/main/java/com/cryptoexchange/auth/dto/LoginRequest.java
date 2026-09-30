package com.cryptoexchange.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

/**
 * Payload for authentication and token issuance.
 *
 * @param email user login email address
 * @param password plaintext credential
 */
public record LoginRequest(
        @NotBlank(message = "Email is required") @Email(message = "Invalid email format")
                String email,
        @NotBlank(message = "Password is required") String password) {

    /** Compact constructor ensuring email is lowercased and trimmed before validation. */
    public LoginRequest {
        email = (email != null) ? email.trim().toLowerCase(java.util.Locale.ROOT) : null;
    }

    /**
     * Sanitized string representation masking sensitive plaintext password to prevent log leaks.
     */
    @Override
    public String toString() {
        return "LoginRequest[email=" + email + ", password=[PROTECTED]]";
    }
}
