package com.cryptoexchange.auth.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Request payload for completing a challenged 2FA login via either a 6-digit TOTP code or a
 * single-use 8-character backup code.
 *
 * @param tempToken short-lived RS256 temporary 2FA token issued by {@code POST /login}
 * @param totpCode 6-digit TOTP code from authenticator app (mutually exclusive with backupCode)
 * @param backupCode 8-character recovery backup code (mutually exclusive with totpCode)
 */
public record Login2faRequest(
        @NotBlank(message = "Temporary token is required")
                @Size(max = 2048, message = "Temporary token must not exceed 2048 characters")
                String tempToken,
        @Pattern(regexp = "^\\d{6}$", message = "TOTP code must be a 6-digit number")
                String totpCode,
        @Size(max = 16, message = "Backup code must not exceed 16 characters") String backupCode) {

    public Login2faRequest {
        totpCode = (totpCode != null && !totpCode.isBlank()) ? totpCode.trim() : null;
        backupCode = (backupCode != null && !backupCode.isBlank()) ? backupCode.trim() : null;
    }

    @JsonIgnore
    @AssertTrue(message = "Exactly one of totpCode or backupCode must be provided")
    public boolean isSingleFactorProvided() {
        return (totpCode != null) ^ (backupCode != null);
    }

    @Override
    public String toString() {
        return "Login2faRequest[tempToken=[PROTECTED], totpCode=[PROTECTED], backupCode=[PROTECTED]]";
    }
}
