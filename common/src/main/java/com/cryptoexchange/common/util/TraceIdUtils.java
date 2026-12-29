package com.cryptoexchange.common.util;

import java.util.UUID;
import java.util.regex.Pattern;

/** Pure-Java helpers for validating, extracting, and generating distributed trace identifiers. */
public final class TraceIdUtils {

    private static final Pattern SAFE_TRACE_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9_-]{1,64}$");
    private static final Pattern TRACE_ID_HEX_PATTERN = Pattern.compile("^[0-9a-fA-F]{32}$");
    private static final String ALL_ZERO_TRACE_ID = "00000000000000000000000000000000";
    private static final String TRACEPARENT_VERSION_PREFIX = "00-";
    private static final int TRACEPARENT_TRACE_ID_START = 3;
    private static final int TRACEPARENT_TRACE_ID_END = 35;

    private TraceIdUtils() {
        // Prevent instantiation of utility class
    }

    /**
     * Trims and validates an incoming trace identifier against the safe character allowlist.
     *
     * @param rawTraceId untrusted trace header value
     * @return sanitized trace ID, or {@code null} when blank or invalid
     */
    public static String sanitize(String rawTraceId) {
        if (rawTraceId == null || rawTraceId.isBlank()) {
            return null;
        }
        String trimmed = rawTraceId.trim();
        return SAFE_TRACE_ID_PATTERN.matcher(trimmed).matches() ? trimmed : null;
    }

    /**
     * Extracts a valid non-zero 32-hex trace ID from a W3C {@code traceparent} header.
     *
     * @param traceparent W3C traceparent header value
     * @return extracted 32-character hex trace ID, or {@code null} if malformed or all-zero
     */
    public static String extractFromTraceparent(String traceparent) {
        if (traceparent == null) {
            return null;
        }
        String trimmed = traceparent.trim();
        if (!trimmed.startsWith(TRACEPARENT_VERSION_PREFIX)
                || trimmed.length() < TRACEPARENT_TRACE_ID_END) {
            return null;
        }
        String traceId = trimmed.substring(TRACEPARENT_TRACE_ID_START, TRACEPARENT_TRACE_ID_END);
        if (!TRACE_ID_HEX_PATTERN.matcher(traceId).matches() || ALL_ZERO_TRACE_ID.equals(traceId)) {
            return null;
        }
        return traceId;
    }

    /**
     * Generates a random 32-character hex trace ID without hyphens.
     *
     * @return generated trace ID
     */
    public static String randomTraceId() {
        return UUID.randomUUID().toString().replace("-", "");
    }
}
