package com.cryptoexchange.common.util;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class TraceIdUtilsTest {

    @Test
    void sanitizeReturnsTrimmedSafeValue() {
        assertThat(TraceIdUtils.sanitize("  abc-123_XYZ  ")).isEqualTo("abc-123_XYZ");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "bad\nid", "bad header", "semi;colon", "<script>"})
    void sanitizeRejectsUnsafeOrBlankValues(String raw) {
        assertThat(TraceIdUtils.sanitize(raw)).isNull();
    }

    @Test
    void sanitizeRejectsValuesLongerThan64Chars() {
        assertThat(TraceIdUtils.sanitize("a".repeat(64))).hasSize(64);
        assertThat(TraceIdUtils.sanitize("a".repeat(65))).isNull();
    }

    @Test
    void extractFromTraceparentReturnsValidHexTraceId() {
        String traceId = "4bf92f3577b34da6a3ce929d0e0e4736";
        String header = "00-" + traceId + "-00f067aa0ba902b7-01";
        assertThat(TraceIdUtils.extractFromTraceparent(header)).isEqualTo(traceId);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(
            strings = {
                "01-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
                "00-short",
                "00-00000000000000000000000000000000-00f067aa0ba902b7-01",
                "00-zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz-00f067aa0ba902b7-01"
            })
    void extractFromTraceparentRejectsInvalidValues(String header) {
        assertThat(TraceIdUtils.extractFromTraceparent(header)).isNull();
    }

    @Test
    void randomTraceIdProduces32HexChars() {
        String id = TraceIdUtils.randomTraceId();
        assertThat(id).matches("^[0-9a-f]{32}$");
        assertThat(TraceIdUtils.randomTraceId()).isNotEqualTo(id);
    }
}
