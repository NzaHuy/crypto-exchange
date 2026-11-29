package com.cryptoexchange.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cryptoexchange.auth.config.TwoFactorProperties;
import java.security.SecureRandom;
import java.util.Base64;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("TwoFactorEncryptionService Unit Tests")
class TwoFactorEncryptionServiceTest {

    private static final String TEST_SECRET = "JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private static TwoFactorEncryptionService createService(String key) {
        return new TwoFactorEncryptionService(new TwoFactorProperties(key, "CryptoExchange"));
    }

    @Test
    @DisplayName("Encrypt and decrypt with fallback in-memory key executes roundtrip successfully")
    void inMemoryKey_RoundtripSuccess() {
        TwoFactorEncryptionService service = createService("");

        String encrypted = service.encrypt(TEST_SECRET);
        assertThat(encrypted).isNotNull().isNotBlank();
        // 12 bytes IV + 32 bytes secret string + 16 bytes tag = 60 bytes -> 80 Base64 chars
        assertThat(encrypted).hasSize(80);

        String decrypted = service.decrypt(encrypted);
        assertThat(decrypted).isEqualTo(TEST_SECRET);
    }

    @Test
    @DisplayName(
            "Encrypt and decrypt with explicit 256-bit Base64 key executes roundtrip successfully")
    void configuredKey_RoundtripSuccess() {
        byte[] rawKey = new byte[32];
        SECURE_RANDOM.nextBytes(rawKey);
        String base64Key = Base64.getEncoder().encodeToString(rawKey);

        TwoFactorEncryptionService service = createService(base64Key);

        String encrypted = service.encrypt(TEST_SECRET);
        assertThat(encrypted).isNotNull().isNotBlank().hasSize(80);

        String decrypted = service.decrypt(encrypted);
        assertThat(decrypted).isEqualTo(TEST_SECRET);
    }

    @Test
    @DisplayName(
            "Encrypting identical plaintext twice produces distinct ciphertexts (unique IV per call)")
    void encrypt_ProducesUniqueCiphertextsDueToFreshIv() {
        TwoFactorEncryptionService service = createService("");

        String encrypted1 = service.encrypt(TEST_SECRET);
        String encrypted2 = service.encrypt(TEST_SECRET);

        assertThat(encrypted1).isNotEqualTo(encrypted2);
        assertThat(service.decrypt(encrypted1)).isEqualTo(TEST_SECRET);
        assertThat(service.decrypt(encrypted2)).isEqualTo(TEST_SECRET);
    }

    @Test
    @DisplayName("Tampered ciphertext fails authentication tag verification during decryption")
    void decrypt_TamperedCiphertext_ThrowsIllegalStateException() {
        TwoFactorEncryptionService service = createService("");

        String encrypted = service.encrypt(TEST_SECRET);
        byte[] bytes = Base64.getDecoder().decode(encrypted);
        // Tamper with ciphertext byte
        bytes[bytes.length - 1] ^= 0x01;
        String tampered = Base64.getEncoder().encodeToString(bytes);

        assertThatThrownBy(() -> service.decrypt(tampered))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Failed to decrypt two-factor secret");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    @DisplayName("Blank plaintext throws IllegalArgumentException on encrypt")
    void encrypt_BlankInput_ThrowsException(String blankInput) {
        TwoFactorEncryptionService service = createService("");

        assertThatThrownBy(() -> service.encrypt(blankInput))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Plaintext secret to encrypt must not be blank");

        assertThatThrownBy(() -> service.encrypt(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Plaintext secret to encrypt must not be blank");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    @DisplayName("Blank ciphertext throws IllegalArgumentException on decrypt")
    void decrypt_BlankInput_ThrowsException(String blankInput) {
        TwoFactorEncryptionService service = createService("");

        assertThatThrownBy(() -> service.decrypt(blankInput))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Ciphertext to decrypt must not be blank");

        assertThatThrownBy(() -> service.decrypt(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Ciphertext to decrypt must not be blank");
    }

    @Test
    @DisplayName("Invalid length configured key throws IllegalArgumentException at initialization")
    void initializeKey_InvalidKeyLength_ThrowsException() {
        byte[] shortKey = new byte[16]; // 128-bit key instead of 256-bit
        String base64ShortKey = Base64.getEncoder().encodeToString(shortKey);

        assertThatThrownBy(() -> createService(base64ShortKey))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Configured 2FA AES key must be exactly 32 bytes");
    }

    @Test
    @DisplayName(
            "Malformed Base64 configured key throws IllegalArgumentException at initialization")
    void initializeKey_MalformedBase64_ThrowsException() {
        assertThatThrownBy(() -> createService("!not-valid-base64!"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Failed to decode Base64 2FA AES key");
    }

    @Test
    @DisplayName("Decrypting payload shorter than IV + tag length throws IllegalArgumentException")
    void decrypt_ShortPayload_ThrowsException() {
        TwoFactorEncryptionService service = createService("");
        byte[] shortBytes = new byte[15]; // Less than 12 (IV) + 16 (tag) = 28 bytes
        String shortBase64 = Base64.getEncoder().encodeToString(shortBytes);

        assertThatThrownBy(() -> service.decrypt(shortBase64))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Ciphertext payload is too short");
    }

    @Test
    @DisplayName("Decrypting malformed Base64 ciphertext throws IllegalArgumentException")
    void decrypt_MalformedBase64_ThrowsException() {
        TwoFactorEncryptionService service = createService("");

        assertThatThrownBy(() -> service.decrypt("!!!not-valid-base64!!!"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Malformed Base64 payload");
    }
}
