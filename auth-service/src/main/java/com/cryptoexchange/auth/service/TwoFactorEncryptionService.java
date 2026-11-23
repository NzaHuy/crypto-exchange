package com.cryptoexchange.auth.service;

import com.cryptoexchange.auth.config.TwoFactorProperties;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Service providing authenticated AES-256-GCM encryption and decryption for two-factor
 * authentication (TOTP) secrets stored in table two_factor_secrets.
 *
 * <p>Enforces NIST SP 800-38D compliance with 12-byte random initialization vectors (IVs) generated
 * uniquely for each encryption operation and a 128-bit authentication tag. Supports external Base64
 * key configuration with transparent in-memory fallback for development and testing.
 */
@Service
public final class TwoFactorEncryptionService {

    private static final Logger log = LoggerFactory.getLogger(TwoFactorEncryptionService.class);

    private static final String ALGORITHM = "AES";
    private static final String CIPHER_TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int GCM_IV_LENGTH_BYTES = 12; // 96 bits per NIST SP 800-38D
    private static final int GCM_TAG_LENGTH_BITS = 128; // 128-bit authentication tag
    private static final int KEY_LENGTH_BYTES = 32; // 256-bit AES key

    private final SecretKey secretKey;
    private final SecureRandom secureRandom;

    public TwoFactorEncryptionService(TwoFactorProperties properties) {
        this.secureRandom = new SecureRandom();
        String configuredKey = properties != null ? properties.aesKey() : null;
        this.secretKey = initializeKey(configuredKey, this.secureRandom);
    }

    private static SecretKey initializeKey(String configuredKeyBase64, SecureRandom secureRandom) {
        if (configuredKeyBase64 != null && !configuredKeyBase64.isBlank()) {
            byte[] decodedKey;
            try {
                decodedKey = Base64.getDecoder().decode(configuredKeyBase64.trim());
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(
                        "Failed to decode Base64 2FA AES key from configuration", e);
            }

            if (decodedKey.length != KEY_LENGTH_BYTES) {
                throw new IllegalArgumentException(
                        "Configured 2FA AES key must be exactly 32 bytes (256 bits), found "
                                + decodedKey.length
                                + " bytes");
            }
            log.info("Initialized TwoFactorEncryptionService with configured AES-256 key");
            return new SecretKeySpec(decodedKey, ALGORITHM);
        }

        log.warn(
                "No 2FA AES encryption key configured (auth.2fa.aes-key). Using ephemeral in-memory"
                        + " 256-bit key for local development/testing. DO NOT USE IN PRODUCTION.");
        byte[] inMemoryKey = new byte[KEY_LENGTH_BYTES];
        secureRandom.nextBytes(inMemoryKey);
        return new SecretKeySpec(inMemoryKey, ALGORITHM);
    }

    /**
     * Encrypts plaintext TOTP secret using AES-256-GCM with a fresh random 12-byte IV.
     *
     * @param plaintext raw secret string to encrypt
     * @return Base64 encoded string formatted as IV (12 bytes) + ciphertext + authentication tag
     * @throws IllegalArgumentException if plaintext is null or blank
     * @throws IllegalStateException if cryptographic encryption fails
     */
    public String encrypt(String plaintext) {
        if (plaintext == null || plaintext.isBlank()) {
            throw new IllegalArgumentException("Plaintext secret to encrypt must not be blank");
        }

        try {
            byte[] iv = new byte[GCM_IV_LENGTH_BYTES];
            secureRandom.nextBytes(iv);

            Cipher cipher = Cipher.getInstance(CIPHER_TRANSFORMATION);
            GCMParameterSpec gcmSpec = new GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv);
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, gcmSpec);

            byte[] plaintextBytes = plaintext.getBytes(StandardCharsets.UTF_8);
            byte[] ciphertextWithTag = cipher.doFinal(plaintextBytes);

            byte[] combined = new byte[iv.length + ciphertextWithTag.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(ciphertextWithTag, 0, combined, iv.length, ciphertextWithTag.length);

            return Base64.getEncoder().encodeToString(combined);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to encrypt two-factor secret with AES-GCM", e);
        }
    }

    /**
     * Decrypts Base64 encoded ciphertext using AES-256-GCM.
     *
     * @param ciphertextBase64 Base64 string containing IV and encrypted payload
     * @return decrypted plaintext secret string
     * @throws IllegalArgumentException if ciphertext is null, blank, or malformed
     * @throws IllegalStateException if decryption or authentication tag verification fails
     */
    public String decrypt(String ciphertextBase64) {
        if (ciphertextBase64 == null || ciphertextBase64.isBlank()) {
            throw new IllegalArgumentException("Ciphertext to decrypt must not be blank");
        }

        byte[] combined;
        try {
            combined = Base64.getDecoder().decode(ciphertextBase64.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "Malformed Base64 payload in encrypted two-factor secret", e);
        }

        int minLength = GCM_IV_LENGTH_BYTES + (GCM_TAG_LENGTH_BITS / 8);
        if (combined.length < minLength) {
            throw new IllegalArgumentException(
                    "Ciphertext payload is too short: "
                            + combined.length
                            + " bytes (minimum "
                            + minLength
                            + " bytes required)");
        }

        try {
            byte[] iv = new byte[GCM_IV_LENGTH_BYTES];
            System.arraycopy(combined, 0, iv, 0, GCM_IV_LENGTH_BYTES);

            int ciphertextLength = combined.length - GCM_IV_LENGTH_BYTES;
            byte[] ciphertextWithTag = new byte[ciphertextLength];
            System.arraycopy(combined, GCM_IV_LENGTH_BYTES, ciphertextWithTag, 0, ciphertextLength);

            Cipher cipher = Cipher.getInstance(CIPHER_TRANSFORMATION);
            GCMParameterSpec gcmSpec = new GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv);
            cipher.init(Cipher.DECRYPT_MODE, secretKey, gcmSpec);

            byte[] plaintextBytes = cipher.doFinal(ciphertextWithTag);
            return new String(plaintextBytes, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to decrypt two-factor secret with AES-GCM", e);
        }
    }
}
