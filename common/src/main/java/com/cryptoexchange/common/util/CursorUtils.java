package com.cryptoexchange.common.util;

import java.nio.charset.StandardCharsets;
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
     * Encodes an instant into a URL-safe Base64 cursor token.
     *
     * @param timestamp instant to encode
     * @return base64 string cursor
     */
    public static String encode(Instant timestamp) {
        Objects.requireNonNull(timestamp, "timestamp must not be null");
        return ENCODER.encodeToString(timestamp.toString().getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Encodes a composite (timestamp, id) into a URL-safe Base64 cursor token.
     *
     * @param timestamp instant of the boundary item
     * @param id unique identifier of the boundary item
     * @return base64 string cursor
     */
    public static String encode(Instant timestamp, UUID id) {
        Objects.requireNonNull(timestamp, "timestamp must not be null");
        Objects.requireNonNull(id, "id must not be null");
        String raw = timestamp.toEpochMilli() + DELIMITER + id;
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
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        try {
            byte[] decoded = DECODER.decode(cursor.trim());
            String raw = new String(decoded, StandardCharsets.UTF_8);
            // Handle numeric epoch millis or ISO-8601 string
            if (raw.contains("-")) {
                return Instant.parse(raw);
            }
            return Instant.ofEpochMilli(Long.parseLong(raw));
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid cursor format: " + cursor, e);
        }
    }

    /**
     * Decodes a composite cursor token into a {@link DecodedCursor}.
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
            byte[] decoded = DECODER.decode(cursor.trim());
            String raw = new String(decoded, StandardCharsets.UTF_8);
            if (raw.contains(DELIMITER)) {
                String[] parts = raw.split(DELIMITER, 2);
                Instant ts = Instant.ofEpochMilli(Long.parseLong(parts[0]));
                UUID id = UUID.fromString(parts[1]);
                return new DecodedCursor(ts, id);
            }
            Instant ts =
                    raw.contains("-")
                            ? Instant.parse(raw)
                            : Instant.ofEpochMilli(Long.parseLong(raw));
            return new DecodedCursor(ts, null);
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid composite cursor format: " + cursor, e);
        }
    }
}
