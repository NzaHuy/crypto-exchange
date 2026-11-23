package com.cryptoexchange.auth.util;

import java.security.SecureRandom;
import java.util.Arrays;

/**
 * Pure Java 21 utility for Base32 encoding, decoding, and cryptographically secure secret
 * generation conforming to RFC 4648 without padding.
 */
public final class Base32Utils {

    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private static final char[] ENCODE_TABLE = ALPHABET.toCharArray();
    private static final byte[] DECODE_TABLE = new byte[128];
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    static {
        Arrays.fill(DECODE_TABLE, (byte) -1);
        for (int i = 0; i < ENCODE_TABLE.length; i++) {
            char c = ENCODE_TABLE[i];
            DECODE_TABLE[c] = (byte) i;
            if (Character.isLetter(c)) {
                DECODE_TABLE[Character.toLowerCase(c)] = (byte) i;
            }
        }
    }

    private Base32Utils() {
        // Prevent instantiation of utility class
    }

    /**
     * Generates a cryptographically secure random secret encoded in unpadded Base32 uppercase.
     *
     * @param byteLength number of random bytes (e.g. 20 bytes for RFC 6238 TOTP)
     * @return unpadded Base32 string (e.g. 32 characters for 20 bytes)
     * @throws IllegalArgumentException if byteLength is not positive
     */
    public static String generateSecret(int byteLength) {
        if (byteLength <= 0) {
            throw new IllegalArgumentException("Byte length must be positive: " + byteLength);
        }
        byte[] buffer = new byte[byteLength];
        SECURE_RANDOM.nextBytes(buffer);
        return encode(buffer);
    }

    /**
     * Encodes arbitrary binary data into unpadded RFC 4648 Base32 uppercase string.
     *
     * @param data byte array to encode
     * @return Base32 encoded string without trailing padding characters
     */
    public static String encode(byte[] data) {
        if (data == null || data.length == 0) {
            return "";
        }

        StringBuilder result = new StringBuilder((data.length * 8 + 4) / 5);
        int buffer = 0;
        int bitsLeft = 0;

        for (byte b : data) {
            buffer = (buffer << 8) | (b & 0xFF);
            bitsLeft += 8;
            while (bitsLeft >= 5) {
                bitsLeft -= 5;
                int index = (buffer >> bitsLeft) & 0x1F;
                result.append(ENCODE_TABLE[index]);
            }
        }

        if (bitsLeft > 0) {
            int index = (buffer << (5 - bitsLeft)) & 0x1F;
            result.append(ENCODE_TABLE[index]);
        }

        return result.toString();
    }

    /**
     * Decodes an unpadded or padded Base32 string (case-insensitive, ignoring whitespace) into raw
     * bytes.
     *
     * @param base32 string to decode
     * @return decoded byte array
     * @throws IllegalArgumentException if input contains illegal Base32 characters
     */
    public static byte[] decode(String base32) {
        if (base32 == null || base32.isEmpty()) {
            return new byte[0];
        }

        String cleaned = base32.trim().replace("-", "").replace(" ", "").replace("=", "");
        if (cleaned.isEmpty()) {
            return new byte[0];
        }

        int outputLength = cleaned.length() * 5 / 8;
        byte[] result = new byte[outputLength];
        int buffer = 0;
        int bitsLeft = 0;
        int index = 0;

        for (int i = 0; i < cleaned.length(); i++) {
            char c = cleaned.charAt(i);
            if (c >= DECODE_TABLE.length || DECODE_TABLE[c] < 0) {
                throw new IllegalArgumentException(
                        "Illegal Base32 character '" + c + "' at position " + i);
            }
            buffer = (buffer << 5) | DECODE_TABLE[c];
            bitsLeft += 5;

            if (bitsLeft >= 8) {
                bitsLeft -= 8;
                if (index < outputLength) {
                    result[index++] = (byte) ((buffer >> bitsLeft) & 0xFF);
                }
            }
        }

        return result;
    }
}
