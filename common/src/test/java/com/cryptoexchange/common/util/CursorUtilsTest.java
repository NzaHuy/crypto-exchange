package com.cryptoexchange.common.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CursorUtilsTest {

    @Test
    @DisplayName("encode and decodeTimestamp should roundtrip successfully for epoch millis")
    void shouldRoundtripTimestamp() {
        Instant original = Instant.parse("2026-09-22T10:15:30.123Z");
        String cursor = CursorUtils.encode(original);

        assertThat(cursor).isNotBlank();
        Instant decoded = CursorUtils.decodeTimestamp(cursor);
        assertThat(decoded).isEqualTo(original);
    }

    @Test
    @DisplayName(
            "decodeTimestamp should throw IllegalArgumentException for non-numeric timestamp cursor")
    void shouldThrowForNonNumericTimestampCursor() {
        String nonNumericCursor =
                java.util.Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString(
                                "2026-09-22T10:15:30.123Z"
                                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));

        assertThatThrownBy(() -> CursorUtils.decodeTimestamp(nonNumericCursor))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid cursor format");
    }

    @Test
    @DisplayName("encode and decode composite cursor (timestamp, UUID) roundtrips successfully")
    void shouldRoundtripCompositeCursor() {
        Instant originalTs = Instant.ofEpochMilli(1790074530000L);
        UUID originalId = UUID.randomUUID();

        String cursor = CursorUtils.encode(originalTs, originalId);
        assertThat(cursor).isNotBlank();

        CursorUtils.DecodedCursor decoded = CursorUtils.decode(cursor);
        assertThat(decoded).isNotNull();
        assertThat(decoded.timestamp()).isEqualTo(originalTs);
        assertThat(decoded.id()).isEqualTo(originalId);

        Instant extractedTs = CursorUtils.decodeTimestamp(cursor);
        assertThat(extractedTs).isEqualTo(originalTs);
    }

    @Test
    @DisplayName("decode should return null for empty or null cursor")
    void shouldReturnNullForBlankCursor() {
        assertThat(CursorUtils.decode(null)).isNull();
        assertThat(CursorUtils.decode("   ")).isNull();
        assertThat(CursorUtils.decodeTimestamp(null)).isNull();
        assertThat(CursorUtils.decodeTimestamp("")).isNull();
    }

    @Test
    @DisplayName("decode should throw IllegalArgumentException for malformed cursor")
    void shouldThrowOnMalformedCursor() {
        assertThatThrownBy(() -> CursorUtils.decode("not-a-valid-base64-!!!"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CursorUtils.decodeTimestamp("not-a-valid-base64-!!!"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
