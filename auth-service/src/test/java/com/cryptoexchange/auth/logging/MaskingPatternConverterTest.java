package com.cryptoexchange.auth.logging;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MaskingPatternConverterTest {

    @Test
    @DisplayName("Returns null or empty when message is null or empty")
    void handlesNullAndEmpty() {
        assertThat(MaskingPatternConverter.maskSensitiveData(null)).isNull();
        assertThat(MaskingPatternConverter.maskSensitiveData("")).isEmpty();
    }

    @Test
    @DisplayName("Masks plaintext passwords in key-value and JSON formats")
    void masksPasswords() {
        String log1 = "User attempted login with password=SamplePassword123&username=alice";
        assertThat(MaskingPatternConverter.maskSensitiveData(log1))
                .isEqualTo("User attempted login with password=[PROTECTED]&username=alice");

        String jsonLog =
                "Payload received: {\"password\": \"SamplePassword123!\", \"email\": \"alice@crypto.local\"}";
        assertThat(MaskingPatternConverter.maskSensitiveData(jsonLog))
                .isEqualTo(
                        "Payload received: {\"password\": \"[PROTECTED]\", \"email\": \"alice@crypto.local\"}");
    }

    @Test
    @DisplayName("Masks Bearer JWT authorization tokens")
    void masksBearerTokens() {
        String log =
                "Request header: Authorization: Bearer dummy-header.dummy-payload.dummy-signature";
        assertThat(MaskingPatternConverter.maskSensitiveData(log))
                .isEqualTo("Request header: Authorization: Bearer [PROTECTED]");
    }

    @Test
    @DisplayName("Masks access tokens, refresh tokens, and TOTP secrets")
    void masksTokensAndSecrets() {
        String log =
                "Issuing tokens: accessToken=sample-token and refreshToken=sample-refresh-token and secret=sample-secret";
        assertThat(MaskingPatternConverter.maskSensitiveData(log))
                .isEqualTo(
                        "Issuing tokens: accessToken=[PROTECTED] and refreshToken=[PROTECTED] and secret=[PROTECTED]");

        String jsonLog =
                "{\"accessToken\": \"sample-jwt\", \"totp\": \"123456\", \"rawRefreshToken\": \"sample-token\"}";
        assertThat(MaskingPatternConverter.maskSensitiveData(jsonLog))
                .isEqualTo(
                        "{\"accessToken\": \"[PROTECTED]\", \"totp\": \"[PROTECTED]\", \"rawRefreshToken\": \"[PROTECTED]\"}");

        String twoFactorLog =
                "{\"qrCodeUri\": \"otpauth://totp/CryptoExchange:alice?secret=JBSWY3DPEHPK3PXP\", \"backupCodes\": [\"3K7P-9W2M\", \"5X8Q-1Z4Y\"]}";
        assertThat(MaskingPatternConverter.maskSensitiveData(twoFactorLog))
                .isEqualTo("{\"qrCodeUri\": \"[PROTECTED]\", \"backupCodes\": [[PROTECTED]]}");

        String challengedLoginLog =
                "{\"tempToken\": \"eyJ.temp.jwt\", \"totpCode\": \"123456\", \"backupCode\": \"3K7P-9W2M\"}";
        assertThat(MaskingPatternConverter.maskSensitiveData(challengedLoginLog))
                .isEqualTo(
                        "{\"tempToken\": \"[PROTECTED]\", \"totpCode\": \"[PROTECTED]\", \"backupCode\": \"[PROTECTED]\"}");
    }

    @Test
    @DisplayName("Leaves non-sensitive log statements unchanged")
    void leavesSafeLogsUnchanged() {
        String log =
                "User registration succeeded for email=alice@crypto.local username=alice_trader";
        assertThat(MaskingPatternConverter.maskSensitiveData(log)).isEqualTo(log);
    }
}
