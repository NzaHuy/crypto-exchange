package com.cryptoexchange.common.util;

import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.Base64;
import java.util.Objects;
import java.util.UUID;

/**
 * Utility for URL-safe Base64 encoding and decoding of pagination cursor tokens.
 *
 * <p>Supports both simple timestamp cursors and tie-breaking composite (timestamp, id) cursors.
 */
public final class CursorUtils {

    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();
    private static final String DELIMITER = "_";

    private CursorUtils() {
        // Prevent instantiation of utility class
    }

    /**
     * Decoded representation of a composite cursor token.
     *
     * @param timestamp timestamp of the cursor boundary
     * @param id tie-breaking unique identifier, or null if timestamp-only cursor
     */
    public record DecodedCursor(Instant timestamp, UUID id) {}

    /**
     * Encodes an instant into a URL-safe Base64 cursor token preserving sub-millisecond precision.
     *
     * @param timestamp instant to encode
     * @return base64 string cursor
     */
    public static String encode(Instant timestamp) {
        Objects.requireNonNull(timestamp, "timestamp must not be null");
        return ENCODER.encodeToString(timestamp.toString().getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Encodes a composite (timestamp, id) into a URL-safe Base64 cursor token preserving
     * sub-millisecond precision.
     *
     * @param timestamp instant of the boundary item
     * @param id unique identifier of the boundary item
     * @return base64 string cursor
     */
    public static String encode(Instant timestamp, UUID id) {
        Objects.requireNonNull(timestamp, "timestamp must not be null");
        Objects.requireNonNull(id, "id must not be null");
        String raw = timestamp.toString() + DELIMITER + id;
        return ENCODER.encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Decodes a cursor token into an {@link Instant}.
     *
     * @param cursor base64 cursor token
     * @return parsed Instant
     * @throws IllegalArgumentException if cursor is malformed
     */
    public static Instant decodeTimestamp(String cursor) {
        DecodedCursor decoded = decode(cursor);
        return decoded == null ? null : decoded.timestamp();
    }

    /**
     * Decodes a composite or timestamp cursor token into a {@link DecodedCursor}.
     *
     * <p>Supports both ISO-8601 timestamps (with nanosecond/microsecond precision) and legacy epoch
     * milliseconds for backward compatibility.
     *
     * @param cursor base64 cursor token
     * @return DecodedCursor containing timestamp and optional ID, or null if cursor is empty
     * @throws IllegalArgumentException if cursor is malformed
     */
    public static DecodedCursor decode(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        try {
            byte[] decodedBytes = DECODER.decode(cursor.trim());
            String raw = new String(decodedBytes, StandardCharsets.UTF_8);
            if (raw.contains(DELIMITER)) {
                String[] parts = raw.split(DELIMITER, 2);
                Instant ts = parseTimestamp(parts[0]);
                UUID id = UUID.fromString(parts[1]);
                return new DecodedCursor(ts, id);
            }
            Instant ts = parseTimestamp(raw);
            return new DecodedCursor(ts, null);
        } catch (IllegalArgumentException | DateTimeException e) {
            throw new IllegalArgumentException("Invalid cursor format: " + cursor, e);
        }
    }

    private static Instant parseTimestamp(String rawTimestamp) {
        try {
            long millis = Long.parseLong(rawTimestamp);
            return Instant.ofEpochMilli(millis);
        } catch (NumberFormatException e) {
            return Instant.parse(rawTimestamp);
        }
    }
}
