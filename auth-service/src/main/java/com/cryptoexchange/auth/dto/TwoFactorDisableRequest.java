package com.cryptoexchange.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * Request payload for disabling two-factor authentication (TOTP) on an authenticated account.
 *
 * @param totpCode 6-digit time-based one-time password from the user's authenticator app
 */
public record TwoFactorDisableRequest(
        @NotBlank(message = "TOTP code must not be blank")
                @Pattern(regexp = "^\\d{6}$", message = "TOTP code must be 6 digits")
                String totpCode) {

    @Override
    public String toString() {
        return "TwoFactorDisableRequest[totpCode=[PROTECTED]]";
    }
}
