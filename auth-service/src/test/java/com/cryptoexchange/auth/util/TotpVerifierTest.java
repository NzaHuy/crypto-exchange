package com.cryptoexchange.auth.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("TotpVerifier Unit Tests")
class TotpVerifierTest {

    // RFC 6238 Appendix B SHA1 test secret: ASCII "12345678901234567890"
    private static final String RFC6238_SECRET =
            Base32Utils.encode("12345678901234567890".getBytes(StandardCharsets.US_ASCII));

    @Test
    @DisplayName("Verifies RFC 6238 test vector at exact time step T0")
    void verify_Rfc6238TestVector_ExactStep() {
        // RFC 6238 Appendix B: T = 59s -> 8-digit 94287082 -> 6-digit 287082
        assertThat(TotpVerifier.verify(RFC6238_SECRET, "287082", Instant.ofEpochSecond(59)))
                .isTrue();
        // T = 1111111109s -> 8-digit 07081804 -> 6-digit 081804
        assertThat(
                        TotpVerifier.verify(
                                RFC6238_SECRET, "081804", Instant.ofEpochSecond(1111111109L)))
                .isTrue();
        // T = 1234567890s -> 8-digit 89005924 -> 6-digit 005924
        assertThat(
                        TotpVerifier.verify(
                                RFC6238_SECRET, "005924", Instant.ofEpochSecond(1234567890L)))
                .isTrue();
    }

    @Test
    @DisplayName("Accepts codes within +/- 1 time step drift window (30s)")
    void verify_WithinTimeDriftWindow_ReturnsTrue() {
        // Code "287082" is valid at step 1 (epoch 30..59s)
        // At epoch 60s (step 2), step 1 is T0 - 1 -> still accepted
        assertThat(TotpVerifier.verify(RFC6238_SECRET, "287082", Instant.ofEpochSecond(60)))
                .isTrue();
        assertThat(TotpVerifier.verify(RFC6238_SECRET, "287082", Instant.ofEpochSecond(89)))
                .isTrue();

        // At epoch 29s (step 0), step 1 is T0 + 1 -> still accepted
        assertThat(TotpVerifier.verify(RFC6238_SECRET, "287082", Instant.ofEpochSecond(29)))
                .isTrue();
    }

    @Test
    @DisplayName("Rejects codes outside +/- 1 time step drift window")
    void verify_OutsideTimeDriftWindow_ReturnsFalse() {
        // Code "287082" is valid for step 1 (epoch 30..59s)
        // At epoch 90s (step 3), step 1 is T0 - 2 -> rejected
        assertThat(TotpVerifier.verify(RFC6238_SECRET, "287082", Instant.ofEpochSecond(90)))
                .isFalse();
    }

    @Test
    @DisplayName("Rejects invalid or malformed TOTP codes")
    void verify_InvalidCode_ReturnsFalse() {
        assertThat(TotpVerifier.verify(RFC6238_SECRET, "000000", Instant.ofEpochSecond(59)))
                .isFalse();
        assertThat(TotpVerifier.verify(RFC6238_SECRET, "12345", Instant.ofEpochSecond(59)))
                .isFalse();
        assertThat(TotpVerifier.verify(RFC6238_SECRET, "abcdef", Instant.ofEpochSecond(59)))
                .isFalse();
        assertThat(TotpVerifier.verify(RFC6238_SECRET, null, Instant.ofEpochSecond(59))).isFalse();
    }

    @Test
    @DisplayName("Throws IllegalArgumentException when secret is null or blank")
    void verify_BlankSecret_ThrowsException() {
        assertThatThrownBy(() -> TotpVerifier.verify(null, "287082", Instant.ofEpochSecond(59)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TotpVerifier.verify("   ", "287082", Instant.ofEpochSecond(59)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
