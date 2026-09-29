package com.cryptoexchange.auth.dto;

import com.cryptoexchange.auth.validation.Utf8ByteSize;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Locale;

/**
 * Data transfer object encapsulating registration credentials and validation constraints.
 *
 * @param email user email address, normalized to trimmed lowercase
 * @param username chosen display/login handle (alphanumeric and underscore, 3-50 chars)
 * @param password raw password complying with complexity rules and BCrypt 72-byte upper limit
 */
public record RegisterRequest(
        @NotBlank(message = "Email is required")
                @Email(message = "Invalid email format")
                @Size(max = 255, message = "Email cannot exceed 255 characters")
                String email,
        @NotBlank(message = "Username is required")
                @Size(min = 3, max = 50, message = "Username must be between 3 and 50 characters")
                @Pattern(
                        regexp = "^[a-zA-Z0-9_]+$",
                        message =
                                "Username can only contain alphanumeric characters and underscores")
                String username,
        @NotBlank(message = "Password is required")
                @Size(min = 8, max = 72, message = "Password must be between 8 and 72 characters")
                @Utf8ByteSize(
                        max = 72,
                        message = "Password must not exceed 72 bytes in UTF-8 encoding")
                @Pattern(
                        regexp = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d).*$",
                        message =
                                "Password must contain at least one uppercase letter, one lowercase"
                                        + " letter, and one digit")
                String password) {

    /** Compact constructor ensuring email is lowercased/trimmed and username is trimmed. */
    public RegisterRequest {
        email = (email != null) ? email.trim().toLowerCase(Locale.ROOT) : null;
        username = (username != null) ? username.trim() : null;
    }

    /**
     * Sanitized string representation masking sensitive plaintext password to prevent log leaks.
     */
    @Override
    public String toString() {
        return "RegisterRequest[email="
                + email
                + ", username="
                + username
                + ", password=[PROTECTED]]";
    }
}
