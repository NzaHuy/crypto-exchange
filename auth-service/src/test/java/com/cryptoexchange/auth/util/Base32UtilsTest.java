package com.cryptoexchange.auth.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@DisplayName("Base32Utils Unit Tests")
class Base32UtilsTest {

    @ParameterizedTest(name = "RFC 4648 test vector: \"{0}\" -> \"{1}\"")
    @CsvSource({
        "'', ''",
        "'f', 'MY'",
        "'fo', 'MZXQ'",
        "'foo', 'MZXW6'",
        "'foob', 'MZXW6YQ'",
        "'foobar', 'MZXW6YTBOI'"
    })
    void rfc4648TestVectors(String input, String expectedBase32) {
        byte[] raw = input.getBytes(StandardCharsets.UTF_8);
        String encoded = Base32Utils.encode(raw);
        assertThat(encoded).isEqualTo(expectedBase32);

        byte[] decoded = Base32Utils.decode(expectedBase32);
        assertThat(decoded).isEqualTo(raw);
    }

    @Test
    @DisplayName("generateSecret(20) generates valid 32-character Base32 secret for RFC 6238 TOTP")
    void generateSecret_ValidLength() {
        String secret1 = Base32Utils.generateSecret(20);
        String secret2 = Base32Utils.generateSecret(20);

        assertThat(secret1).hasSize(32);
        assertThat(secret2).hasSize(32);
        assertThat(secret1).isNotEqualTo(secret2);
        assertThat(secret1).matches("^[A-Z2-7]{32}$");

        byte[] decoded = Base32Utils.decode(secret1);
        assertThat(decoded).hasSize(20);
    }

    @Test
    @DisplayName("generateSecret with non-positive length throws IllegalArgumentException")
    void generateSecret_NonPositiveLength_ThrowsException() {
        assertThatThrownBy(() -> Base32Utils.generateSecret(0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Byte length must be positive");

        assertThatThrownBy(() -> Base32Utils.generateSecret(-5))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Byte length must be positive");
    }

    @Test
    @DisplayName("decode ignores whitespace, hyphens, padding and is case-insensitive")
    void decode_FormattingTolerant() {
        byte[] expected = "foobar".getBytes(StandardCharsets.UTF_8);
        byte[] decodedLower = Base32Utils.decode("mzxw6ytboi");
        byte[] decodedPadded = Base32Utils.decode("MZXW6YTBOI======");
        byte[] decodedHyphenated = Base32Utils.decode("MZXW-6YTB-OI");
        byte[] decodedSpaced = Base32Utils.decode("  MZXW 6YTB OI  ");

        assertThat(decodedLower).isEqualTo(expected);
        assertThat(decodedPadded).isEqualTo(expected);
        assertThat(decodedHyphenated).isEqualTo(expected);
        assertThat(decodedSpaced).isEqualTo(expected);
    }

    @Test
    @DisplayName("decode with invalid characters throws IllegalArgumentException")
    void decode_InvalidCharacters_ThrowsException() {
        assertThatThrownBy(
                        () -> Base32Utils.decode("MZXW6YTBO1")) // '1' is invalid in RFC 4648 Base32
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Illegal Base32 character");

        assertThatThrownBy(() -> Base32Utils.decode("MZXW6YTBO8")) // '8' is invalid
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Illegal Base32 character");

        assertThatThrownBy(() -> Base32Utils.decode("MZXW6YTBO9")) // '9' is invalid
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Illegal Base32 character");
    }

    @Test
    @DisplayName("encode and decode handle null and empty inputs safely")
    void nullAndEmptyInputs() {
        assertThat(Base32Utils.encode(null)).isEmpty();
        assertThat(Base32Utils.encode(new byte[0])).isEmpty();
        assertThat(Base32Utils.decode(null)).isEmpty();
        assertThat(Base32Utils.decode("")).isEmpty();
        assertThat(Base32Utils.decode("   ")).isEmpty();
    }
}
