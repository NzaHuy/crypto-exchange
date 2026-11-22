package com.cryptoexchange.marketdata.seeder.parser;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cryptoexchange.marketdata.seeder.dto.BinanceHistoricalKline;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BinanceKlineParserTest {

    private final BinanceKlineParser parser = new BinanceKlineParser(new ObjectMapper());

    @Test
    @DisplayName("Should successfully parse a valid Binance klines JSON array")
    void shouldParseValidKlinesJson() {
        String json =
                """
                [
                  [
                    1700000000000,
                    "36000.50",
                    "36200.00",
                    "35900.00",
                    "36150.75",
                    "12.34567800",
                    1700000059999,
                    "445678.12345678",
                    152,
                    "6.00000000",
                    "216000.00000000",
                    "0"
                  ]
                ]
                """;

        List<BinanceHistoricalKline> klines = parser.parseKlines(json);

        assertThat(klines).hasSize(1);
        BinanceHistoricalKline kline = klines.get(0);
        assertThat(kline.openTime()).isEqualTo(Instant.ofEpochMilli(1700000000000L));
        assertThat(kline.openPrice()).isEqualByComparingTo("36000.50");
        assertThat(kline.highPrice()).isEqualByComparingTo("36200.00");
        assertThat(kline.lowPrice()).isEqualByComparingTo("35900.00");
        assertThat(kline.closePrice()).isEqualByComparingTo("36150.75");
        assertThat(kline.volume()).isEqualByComparingTo("12.34567800");
        assertThat(kline.closeTime()).isEqualTo(Instant.ofEpochMilli(1700000059999L));
        assertThat(kline.quoteVolume()).isEqualByComparingTo("445678.12345678");
        assertThat(kline.tradeCount()).isEqualTo(152L);
    }

    @Test
    @DisplayName("Should return empty list for null, blank, or empty JSON array")
    void shouldReturnEmptyListForBlankOrEmpty() {
        assertThat(parser.parseKlines(null)).isEmpty();
        assertThat(parser.parseKlines("")).isEmpty();
        assertThat(parser.parseKlines("   ")).isEmpty();
        assertThat(parser.parseKlines("[]")).isEmpty();
    }

    @Test
    @DisplayName("Should throw IllegalArgumentException when root is not a JSON array")
    void shouldThrowWhenRootIsNotArray() {
        assertThatThrownBy(() -> parser.parseKlines("{\"code\":-1121,\"msg\":\"Invalid symbol\"}"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Expected Binance klines response to be a JSON array");
    }

    @Test
    @DisplayName("Should throw IllegalArgumentException when kline element has fewer than 9 fields")
    void shouldThrowWhenKlineHasFewerFields() {
        String json = "[[1700000000000, \"36000.50\"]]";
        assertThatThrownBy(() -> parser.parseKlines(json))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("expected array with >= 9 items");
    }

    @Test
    @DisplayName("Should throw IllegalArgumentException for malformed JSON syntax")
    void shouldThrowForMalformedJson() {
        assertThatThrownBy(() -> parser.parseKlines("[[invalid"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Malformed JSON payload");
    }

    @Test
    @DisplayName("Should validate financial invariants in BinanceHistoricalKline")
    void shouldValidateFinancialInvariants() {
        Instant open = Instant.ofEpochMilli(1000);
        Instant close = Instant.ofEpochMilli(2000);

        // high < low
        assertThatThrownBy(
                        () ->
                                new BinanceHistoricalKline(
                                        open,
                                        new BigDecimal("100"),
                                        new BigDecimal("90"),
                                        new BigDecimal("95"),
                                        new BigDecimal("92"),
                                        BigDecimal.ONE,
                                        close,
                                        BigDecimal.ONE,
                                        1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("highPrice cannot be lower than lowPrice");

        // high < open
        assertThatThrownBy(
                        () ->
                                new BinanceHistoricalKline(
                                        open,
                                        new BigDecimal("105"),
                                        new BigDecimal("100"),
                                        new BigDecimal("90"),
                                        new BigDecimal("95"),
                                        BigDecimal.ONE,
                                        close,
                                        BigDecimal.ONE,
                                        1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("highPrice must be >= openPrice and closePrice");

        // low > close
        assertThatThrownBy(
                        () ->
                                new BinanceHistoricalKline(
                                        open,
                                        new BigDecimal("100"),
                                        new BigDecimal("110"),
                                        new BigDecimal("95"),
                                        new BigDecimal("90"),
                                        BigDecimal.ONE,
                                        close,
                                        BigDecimal.ONE,
                                        1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("lowPrice must be <= openPrice and closePrice");

        // negative volume
        assertThatThrownBy(
                        () ->
                                new BinanceHistoricalKline(
                                        open,
                                        new BigDecimal("100"),
                                        new BigDecimal("110"),
                                        new BigDecimal("90"),
                                        new BigDecimal("105"),
                                        new BigDecimal("-1"),
                                        close,
                                        BigDecimal.ONE,
                                        1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("volume cannot be negative");

        // negative trade count
        assertThatThrownBy(
                        () ->
                                new BinanceHistoricalKline(
                                        open,
                                        new BigDecimal("100"),
                                        new BigDecimal("110"),
                                        new BigDecimal("90"),
                                        new BigDecimal("105"),
                                        BigDecimal.ONE,
                                        close,
                                        BigDecimal.ONE,
                                        -1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tradeCount cannot be negative");

        // closeTime before openTime
        assertThatThrownBy(
                        () ->
                                new BinanceHistoricalKline(
                                        close,
                                        new BigDecimal("100"),
                                        new BigDecimal("110"),
                                        new BigDecimal("90"),
                                        new BigDecimal("105"),
                                        BigDecimal.ONE,
                                        open,
                                        BigDecimal.ONE,
                                        1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("closeTime cannot be before openTime");
    }
}
