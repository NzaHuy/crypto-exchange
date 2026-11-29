package com.cryptoexchange.auth.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TotpKeyUriBuilderTest {

    @Test
    @DisplayName("Builds standard otpauth URI with properly escaped parameters")
    void build_createsCompliantOtpauthUri() {
        String uri =
                TotpKeyUriBuilder.build(
                        "CryptoExchange",
                        "alice+crypto@example.com",
                        "JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP");

        assertThat(uri)
                .isEqualTo(
                        "otpauth://totp/CryptoExchange:alice%2Bcrypto%40example.com"
                                + "?secret=JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP"
                                + "&issuer=CryptoExchange"
                                + "&algorithm=SHA1"
                                + "&digits=6"
                                + "&period=30");
    }

    @Test
    @DisplayName("Handles spaces in issuer using %20 instead of plus")
    void build_escapesSpacesWithPercent20() {
        String uri =
                TotpKeyUriBuilder.build(
                        "Crypto Exchange Global",
                        "bob@example.com",
                        "JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP");

        assertThat(uri).contains("Crypto%20Exchange%20Global");
        assertThat(uri).doesNotContain("Crypto+Exchange+Global");
    }

    @Test
    @DisplayName("Throws NullPointerException on null parameters")
    void build_nullParameters_throwsException() {
        assertThatThrownBy(() -> TotpKeyUriBuilder.build(null, "bob@example.com", "SECRET"))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("issuer");

        assertThatThrownBy(() -> TotpKeyUriBuilder.build("Issuer", null, "SECRET"))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("accountEmail");

        assertThatThrownBy(() -> TotpKeyUriBuilder.build("Issuer", "bob@example.com", null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("secret");
    }
}
