package com.cryptoexchange.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.text.Normalizer;

/**
 * Request payload record for updating user profile attributes per Issue #111 and ADR 0016.
 *
 * @param nickname chosen display name, required, length up to 100, Unicode-safe
 */
public record UpdateProfileRequest(
        @NotBlank(message = "Nickname is required")
                @Size(max = 100, message = "Nickname must not exceed 100 characters")
                @Pattern(
                        regexp = "^[a-zA-Z0-9\\p{L}\\p{M}]+([ _.-][a-zA-Z0-9\\p{L}\\p{M}]+)*$",
                        message = "Nickname contains invalid characters or consecutive spaces")
                String nickname) {

    public UpdateProfileRequest {
        if (nickname != null) {
            nickname =
                    Normalizer.normalize(nickname, Normalizer.Form.NFC)
                            .replaceAll("^[\\p{Zs}\\s]+|[\\p{Zs}\\s]+$", "");
        }
    }
}
