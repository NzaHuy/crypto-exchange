package com.cryptoexchange.marketdata.dto.response;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cryptoexchange.common.enums.CandleInterval;
import com.cryptoexchange.common.response.ApiResponse;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class KlineResponseTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @DisplayName(
            "KlineResponse.of computes closeTime as openTime + interval - 1ms and serializes as 12-element Binance array")
    void shouldComputeCloseTimeAndSerializeAsBinanceArray() throws Exception {
        Instant openTime = Instant.parse("2026-11-01T00:00:00Z");
        KlineResponse kline =
                KlineResponse.of(
                        CandleInterval.ONE_MINUTE,
                        openTime,
                        new BigDecimal("65000.00000000"),
                        new BigDecimal("65500.00000000"),
                        new BigDecimal("64800.00000000"),
                        new BigDecimal("65300.00000000"),
                        new BigDecimal("12.34567890"),
                        new BigDecimal("805432.10000000"),
                        42L);

        assertThat(kline.openTime()).isEqualTo(openTime.toEpochMilli());
        assertThat(kline.closeTime()).isEqualTo(openTime.toEpochMilli() + 60_000L - 1L);

        String json = objectMapper.writeValueAsString(ApiResponse.ok(List.of(kline)));
        JsonNode root = objectMapper.readTree(json);
        JsonNode row = root.get("data").get(0);

        assertThat(row.isArray()).isTrue();
        assertThat(row.size()).isEqualTo(12);
        assertThat(row.get(0).isIntegralNumber()).isTrue();
        assertThat(row.get(0).asLong()).isEqualTo(openTime.toEpochMilli());
        assertThat(row.get(1).isTextual()).isTrue();
        assertThat(row.get(1).asText()).isEqualTo("65000.00000000");
        assertThat(row.get(2).asText()).isEqualTo("65500.00000000");
        assertThat(row.get(3).asText()).isEqualTo("64800.00000000");
        assertThat(row.get(4).asText()).isEqualTo("65300.00000000");
        assertThat(row.get(5).asText()).isEqualTo("12.34567890");
        assertThat(row.get(6).isIntegralNumber()).isTrue();
        assertThat(row.get(6).asLong()).isEqualTo(openTime.toEpochMilli() + 59_999L);
        assertThat(row.get(7).asText()).isEqualTo("805432.10000000");
        assertThat(row.get(8).isIntegralNumber()).isTrue();
        assertThat(row.get(8).asLong()).isEqualTo(42L);
        assertThat(row.get(9).asText()).isEqualTo("0");
        assertThat(row.get(10).asText()).isEqualTo("0");
        assertThat(row.get(11).asText()).isEqualTo("0");
    }

    @Test
    @DisplayName(
            "KlineResponse formats very small and very large decimals without scientific notation")
    void shouldFormatDecimalsWithoutScientificNotation() throws Exception {
        Instant openTime = Instant.parse("2026-11-01T00:00:00Z");
        KlineResponse kline =
                KlineResponse.of(
                        CandleInterval.ONE_DAY,
                        openTime,
                        new BigDecimal("1E-8"),
                        new BigDecimal("1E+7"),
                        new BigDecimal("1E-8"),
                        new BigDecimal("0.00000001"),
                        new BigDecimal("1000000.00000000"),
                        new BigDecimal("1000000000.00000000"),
                        1L);

        assertThat(kline.closeTime()).isEqualTo(openTime.toEpochMilli() + 86_400_000L - 1L);

        JsonNode row = objectMapper.readTree(objectMapper.writeValueAsString(kline));
        assertThat(row.get(1).asText()).isEqualTo("0.00000001");
        assertThat(row.get(2).asText()).isEqualTo("10000000");
    }

    @Test
    @DisplayName("KlineResponse rejects null required fields and negative tradeCount")
    void shouldValidateRequiredFields() {
        Instant openTime = Instant.parse("2026-11-01T00:00:00Z");
        BigDecimal one = BigDecimal.ONE;

        assertThatThrownBy(() -> KlineResponse.of(null, openTime, one, one, one, one, one, one, 1L))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(
                        () ->
                                KlineResponse.of(
                                        CandleInterval.ONE_MINUTE,
                                        null,
                                        one,
                                        one,
                                        one,
                                        one,
                                        one,
                                        one,
                                        1L))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new KlineResponse(1000L, one, one, one, one, one, 999L, one, 1L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("closeTime");
        assertThatThrownBy(() -> new KlineResponse(1000L, one, one, one, one, one, 2000L, one, -1L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tradeCount");
    }
}
