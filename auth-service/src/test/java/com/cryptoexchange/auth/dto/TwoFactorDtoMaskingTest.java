package com.cryptoexchange.auth.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("2FA DTO Sensitive Credential Masking Tests")
class TwoFactorDtoMaskingTest {

    @Test
    @DisplayName("TwoFactorDisableRequest.toString masks totpCode")
    void disableRequestToString_masksTotpCode() {
        TwoFactorDisableRequest request = new TwoFactorDisableRequest("123456");

        String str = request.toString();

        assertThat(str).contains("[PROTECTED]");
        assertThat(str).doesNotContain("123456");
    }

    @Test
    @DisplayName("TwoFactorVerifyRequest.toString masks totpCode")
    void verifyRequestToString_masksTotpCode() {
        TwoFactorVerifyRequest request = new TwoFactorVerifyRequest("654321");

        String str = request.toString();

        assertThat(str).contains("[PROTECTED]");
        assertThat(str).doesNotContain("654321");
    }

    @Test
    @DisplayName("Login2faRequest.toString masks tempToken, totpCode, and backupCode")
    void login2faRequestToString_masksAllCredentials() {
        Login2faRequest request = new Login2faRequest("eyJ.secret.tempToken", null, "3K7P-9W2M");

        String str = request.toString();

        assertThat(str).contains("[PROTECTED]");
        assertThat(str).doesNotContain("eyJ.secret.tempToken");
        assertThat(str).doesNotContain("3K7P-9W2M");
    }

    @Test
    @DisplayName("TwoFactorSetupResponse.toString masks secret, qrCodeUri, and backupCodes")
    void setupResponseToString_masksAllSecrets() {
        TwoFactorSetupResponse response =
                new TwoFactorSetupResponse(
                        "JBSWY3DPEHPK3PXP",
                        "otpauth://totp/CryptoExchange:alice@crypto.local?secret=JBSWY3DPEHPK3PXP",
                        List.of("3K7P-9W2M", "5X8Q-1Z4Y"));

        String str = response.toString();

        assertThat(str).contains("[PROTECTED]");
        assertThat(str).doesNotContain("JBSWY3DPEHPK3PXP");
        assertThat(str).doesNotContain("otpauth://");
        assertThat(str).doesNotContain("3K7P-9W2M");
        assertThat(str).doesNotContain("5X8Q-1Z4Y");
    }
}
