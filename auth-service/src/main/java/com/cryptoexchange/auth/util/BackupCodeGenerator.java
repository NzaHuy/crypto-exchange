package com.cryptoexchange.auth.util;

import java.security.SecureRandom;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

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
     * Generates a specified number of distinct formatted single-use backup codes.
     *
     * @param count number of backup codes to generate
     * @return unmodifiable list of unique formatted backup codes (e.g., "3K7P-9W2M")
     */
    public static List<String> generateCodes(int count) {
        if (count <= 0) {
            return Collections.emptyList();
        }

        Set<String> codes = new LinkedHashSet<>(count);
        while (codes.size() < count) {
            char[] chars = new char[RAW_CODE_LENGTH];
            for (int j = 0; j < RAW_CODE_LENGTH; j++) {
                int index = SECURE_RANDOM.nextInt(ALPHABET.length());
                chars[j] = ALPHABET.charAt(index);
            }
            codes.add(new String(chars, 0, 4) + "-" + new String(chars, 4, 4));
        }
        return List.copyOf(codes);
    }

    /**
     * Formats an 8-character raw code into standard {@code XXXX-XXXX} representation.
     *
     * @param input raw or partially formatted backup code
     * @return formatted code with hyphen delimiter
     */
    public static String format(String input) {
        if (input == null) {
            return "";
        }
        String cleaned = input.replace("-", "").trim().toUpperCase(Locale.ROOT);
        if (cleaned.length() == RAW_CODE_LENGTH) {
            return cleaned.substring(0, 4) + "-" + cleaned.substring(4);
        }
        return cleaned;
    }

    /**
     * Normalizes a backup code by stripping hyphens, spaces, and converting to uppercase.
     *
     * @param input user-entered backup code
     * @return normalized 8-character code
     */
    public static String normalize(String input) {
        if (input == null) {
            return "";
        }
        return input.replaceAll("[-\\s]", "").toUpperCase(Locale.ROOT);
    }
}
