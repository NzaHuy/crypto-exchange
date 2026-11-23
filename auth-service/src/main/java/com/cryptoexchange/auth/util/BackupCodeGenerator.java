package com.cryptoexchange.auth.util;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Utility for generating cryptographically secure two-factor recovery backup codes.
 *
 * <p>Codes are sampled from an unambiguous 32-character alphabet (omitting 0, O, 1, I, l) and
 * formatted as {@code XXXX-XXXX} for human readability and transcription safety.
 */
public final class BackupCodeGenerator {

    public static final String ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    public static final int RAW_CODE_LENGTH = 8;
    public static final int DEFAULT_CODE_COUNT = 10;

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private BackupCodeGenerator() {}

    /**
     * Generates a specified number of formatted single-use backup codes.
     *
     * @param count number of backup codes to generate
     * @return unmodifiable list of formatted backup codes (e.g., "3K7P-9W2M")
     */
    public static List<String> generateCodes(int count) {
        if (count <= 0) {
            return Collections.emptyList();
        }

        List<String> codes = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            char[] chars = new char[RAW_CODE_LENGTH];
            for (int j = 0; j < RAW_CODE_LENGTH; j++) {
                int index = SECURE_RANDOM.nextInt(ALPHABET.length());
                chars[j] = ALPHABET.charAt(index);
            }
            codes.add(new String(chars, 0, 4) + "-" + new String(chars, 4, 4));
        }
        return Collections.unmodifiableList(codes);
    }
}
