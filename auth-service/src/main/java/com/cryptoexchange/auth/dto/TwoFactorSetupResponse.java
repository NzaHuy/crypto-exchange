package com.cryptoexchange.auth.dto;

import java.util.List;

/**
 * Data transfer object encapsulating two-factor authentication enrollment credentials returned
 * exclusively once to the client upon setup initiation.
 *
 * @param secret unpadded Base32 shared TOTP secret key for manual entry
 * @param qrCodeUri standard otpauth:// URI for authenticator app QR code scanning
 * @param backupCodes list of 10 single-use plaintext backup codes in XXXX-XXXX format
 */
public record TwoFactorSetupResponse(String secret, String qrCodeUri, List<String> backupCodes) {

    public TwoFactorSetupResponse {
        backupCodes = backupCodes != null ? List.copyOf(backupCodes) : List.of();
    }

    @Override
    public String toString() {
        return "TwoFactorSetupResponse[secret=[PROTECTED], qrCodeUri=[PROTECTED], backupCodes=[PROTECTED]]";
    }
}
