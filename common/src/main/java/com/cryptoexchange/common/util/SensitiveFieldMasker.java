package com.cryptoexchange.common.util;

import java.util.List;
import java.util.Locale;

/**
 * Pure-Java utility for masking sensitive credential and authentication fields in validation error
 * payloads.
 */
public final class SensitiveFieldMasker {

    /** Replacement marker emitted in place of sensitive rejected field values. */
    public static final String MASK = "[PROTECTED]";

    private static final List<String> SENSITIVE_TOKENS =
            List.of("password", "secret", "token", "totp", "backupcode", "apikey", "credential");

    private SensitiveFieldMasker() {
        // Prevent instantiation of utility class
    }

    /**
     * Returns {@code true} when the given field name refers to a sensitive credential or secret.
     * Matches case-insensitively after stripping underscore and hyphen separators.
     *
     * @param fieldName request field or property path name
     * @return whether the field value must be redacted
     */
    public static boolean isSensitiveField(String fieldName) {
        if (fieldName == null || fieldName.isBlank()) {
            return false;
        }
        String normalized = fieldName.toLowerCase(Locale.ROOT).replace("_", "").replace("-", "");
        for (String token : SENSITIVE_TOKENS) {
            if (normalized.contains(token)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Redacts {@code rejectedValue} with {@link #MASK} when {@code fieldName} is sensitive;
     * otherwise returns {@code rejectedValue} unchanged (preserving {@code null}).
     *
     * @param fieldName request field or property path name
     * @param rejectedValue submitted value that failed validation
     * @return masked marker or original value
     */
    public static Object maskIfSensitive(String fieldName, Object rejectedValue) {
        return isSensitiveField(fieldName) ? MASK : rejectedValue;
    }
}
