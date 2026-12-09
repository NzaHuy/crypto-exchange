package com.cryptoexchange.marketdata.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.enums.CandleInterval;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.dto.response.KlineResponse;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class KlineRepositoryTest {

    private JdbcTemplate jdbcTemplate;
    private KlineRepository repository;

    @BeforeEach
    void setUp() {
        jdbcTemplate = mock(JdbcTemplate.class);
        repository = new KlineRepository(jdbcTemplate);
    }

    @Test
    @DisplayName("Constructor should reject null JdbcTemplate")
    void constructorShouldRejectNull() {
        assertThatThrownBy(() -> new KlineRepository(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("jdbcTemplate must not be null");
    }

    @Test
    @DisplayName("findKlines should reject null symbol, null interval, and non-positive limit")
    void findKlinesShouldValidateArguments() {
        Symbol symbol = Symbol.of("BTC_USDT");
        assertThatThrownBy(
                        () ->
                                repository.findKlines(
                                        null, CandleInterval.ONE_MINUTE, null, null, 10))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("symbol must not be null");
        assertThatThrownBy(() -> repository.findKlines(symbol, null, null, null, 10))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("interval must not be null");
        assertThatThrownBy(
                        () ->
                                repository.findKlines(
                                        symbol, CandleInterval.ONE_MINUTE, null, null, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("limit");
    }

    @ParameterizedTest
    @CsvSource({
        "1m, candles_1m",
        "5m, candles_5m",
        "15m, candles_15m",
        "1h, candles_1h",
        "4h, candles_4h",
        "1d, candles_1d"
    })
    @DisplayName("findKlines should query the continuous aggregate view matching CandleInterval")
    void findKlinesShouldTargetExpectedContinuousAggregateView(String code, String expectedView) {
        Symbol symbol = Symbol.of("BTC_USDT");
        CandleInterval interval = CandleInterval.fromCode(code);
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);

        when(jdbcTemplate.query(sqlCaptor.capture(), any(RowMapper.class), eq("BTC_USDT"), eq(500)))
                .thenReturn(List.of());

        repository.findKlines(symbol, interval, null, null, 500);

        assertThat(sqlCaptor.getValue()).contains("FROM " + expectedView);
    }

    @Test
    @DisplayName(
            "findKlines without startTime or endTime queries DESC and reverses rows to chronological ASC")
    void findKlinesWithoutBoundsQueriesDescAndReversesToAsc() {
        Symbol symbol = Symbol.of("BTC_USDT");
        KlineResponse newer = sampleKline(Instant.parse("2026-11-01T00:02:00Z"));
        KlineResponse older = sampleKline(Instant.parse("2026-11-01T00:01:00Z"));

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(jdbcTemplate.query(sqlCaptor.capture(), any(RowMapper.class), eq("BTC_USDT"), eq(100)))
                .thenReturn(List.of(newer, older));

        List<KlineResponse> result =
                repository.findKlines(symbol, CandleInterval.ONE_MINUTE, null, null, 100);

        assertThat(sqlCaptor.getValue())
                .contains("FROM candles_1m")
                .contains("ORDER BY bucket DESC")
                .contains("LIMIT ?");
        assertThat(result).containsExactly(older, newer);
    }

    @Test
    @DisplayName(
            "findKlines with only endTime queries bucket <= endTime DESC and reverses rows to ASC")
    void findKlinesWithEndTimeOnlyQueriesDescAndReversesToAsc() {
        Symbol symbol = Symbol.of("BTC_USDT");
        Instant endTime = Instant.parse("2026-11-01T01:00:00Z");
        OffsetDateTime endOdt = OffsetDateTime.ofInstant(endTime, ZoneOffset.UTC);

        KlineResponse newer = sampleKline(Instant.parse("2026-11-01T00:59:00Z"));
        KlineResponse older = sampleKline(Instant.parse("2026-11-01T00:58:00Z"));

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(jdbcTemplate.query(
                        sqlCaptor.capture(),
                        any(RowMapper.class),
                        eq("BTC_USDT"),
                        eq(endOdt),
                        eq(50)))
                .thenReturn(List.of(newer, older));

        List<KlineResponse> result =
                repository.findKlines(symbol, CandleInterval.ONE_MINUTE, null, endTime, 50);

        assertThat(sqlCaptor.getValue())
                .contains("bucket <= ?")
                .contains("ORDER BY bucket DESC")
                .contains("LIMIT ?");
        assertThat(result).containsExactly(older, newer);
    }

    @Test
    @DisplayName("findKlines with only startTime queries bucket >= startTime ASC directly")
    void findKlinesWithStartTimeOnlyQueriesAscDirectly() {
        Symbol symbol = Symbol.of("BTC_USDT");
        Instant startTime = Instant.parse("2026-11-01T00:00:00Z");
        OffsetDateTime startOdt = OffsetDateTime.ofInstant(startTime, ZoneOffset.UTC);

        KlineResponse older = sampleKline(Instant.parse("2026-11-01T00:00:00Z"));
        KlineResponse newer = sampleKline(Instant.parse("2026-11-01T00:01:00Z"));

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(jdbcTemplate.query(
                        sqlCaptor.capture(),
                        any(RowMapper.class),
                        eq("BTC_USDT"),
                        eq(startOdt),
                        eq(50)))
                .thenReturn(List.of(older, newer));

        List<KlineResponse> result =
                repository.findKlines(symbol, CandleInterval.ONE_MINUTE, startTime, null, 50);

        assertThat(sqlCaptor.getValue())
                .contains("bucket >= ?")
                .contains("ORDER BY bucket ASC")
                .contains("LIMIT ?");
        assertThat(result).containsExactly(older, newer);
    }

    @Test
    @DisplayName(
            "findKlines with both startTime and endTime queries bucket >= startTime AND bucket <= endTime ASC")
    void findKlinesWithBothBoundsQueriesAscDirectly() {
        Symbol symbol = Symbol.of("BTC_USDT");
        Instant startTime = Instant.parse("2026-11-01T00:00:00Z");
        Instant endTime = Instant.parse("2026-11-01T00:10:00Z");
        OffsetDateTime startOdt = OffsetDateTime.ofInstant(startTime, ZoneOffset.UTC);
        OffsetDateTime endOdt = OffsetDateTime.ofInstant(endTime, ZoneOffset.UTC);

        KlineResponse older = sampleKline(Instant.parse("2026-11-01T00:00:00Z"));
        KlineResponse newer = sampleKline(Instant.parse("2026-11-01T00:05:00Z"));

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(jdbcTemplate.query(
                        sqlCaptor.capture(),
                        any(RowMapper.class),
                        eq("BTC_USDT"),
                        eq(startOdt),
                        eq(endOdt),
                        eq(50)))
                .thenReturn(List.of(older, newer));

        List<KlineResponse> result =
                repository.findKlines(symbol, CandleInterval.FIVE_MINUTES, startTime, endTime, 50);

        assertThat(sqlCaptor.getValue())
                .contains("FROM candles_5m")
                .contains("bucket >= ?")
                .contains("bucket <= ?")
                .contains("ORDER BY bucket ASC")
                .contains("LIMIT ?");
        assertThat(result).containsExactly(older, newer);
    }

    @Test
    @DisplayName("KlineRowMapper should map ResultSet row and validate non-null columns")
    void klineRowMapperShouldMapAndValidateRow() throws Exception {
        OffsetDateTime bucket = OffsetDateTime.parse("2026-11-01T00:00:00Z");

        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("bucket", OffsetDateTime.class)).thenReturn(bucket);
        when(rs.getBigDecimal("open")).thenReturn(new BigDecimal("30000.00000000"));
        when(rs.getBigDecimal("high")).thenReturn(new BigDecimal("31000.00000000"));
        when(rs.getBigDecimal("low")).thenReturn(new BigDecimal("29500.00000000"));
        when(rs.getBigDecimal("close")).thenReturn(new BigDecimal("30500.00000000"));
        when(rs.getBigDecimal("volume")).thenReturn(new BigDecimal("4.50000000"));
        when(rs.getBigDecimal("quote_volume")).thenReturn(new BigDecimal("136250.00000000"));
        when(rs.getLong("trade_count")).thenReturn(3L);

        ArgumentCaptor<RowMapper<KlineResponse>> mapperCaptor =
                ArgumentCaptor.forClass(RowMapper.class);
        when(jdbcTemplate.query(
                        anyString(), mapperCaptor.capture(), anyString(), any(Integer.class)))
                .thenReturn(List.of());

        repository.findKlines(Symbol.of("BTC_USDT"), CandleInterval.FIVE_MINUTES, null, null, 10);
        RowMapper<KlineResponse> mapper = mapperCaptor.getValue();

        KlineResponse mapped = mapper.mapRow(rs, 1);
        assertThat(mapped).isNotNull();
        assertThat(mapped.openTime()).isEqualTo(bucket.toInstant().toEpochMilli());
        assertThat(mapped.closeTime()).isEqualTo(bucket.toInstant().toEpochMilli() + 300_000L - 1L);
        assertThat(mapped.open()).isEqualByComparingTo("30000.00000000");
        assertThat(mapped.high()).isEqualByComparingTo("31000.00000000");
        assertThat(mapped.low()).isEqualByComparingTo("29500.00000000");
        assertThat(mapped.close()).isEqualByComparingTo("30500.00000000");
        assertThat(mapped.volume()).isEqualByComparingTo("4.50000000");
        assertThat(mapped.quoteVolume()).isEqualByComparingTo("136250.00000000");
        assertThat(mapped.tradeCount()).isEqualTo(3L);

        // Null bucket should throw SQLException
        when(rs.getObject("bucket", OffsetDateTime.class)).thenReturn(null);
        assertThatThrownBy(() -> mapper.mapRow(rs, 1))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("bucket");

        // Null BigDecimal column should throw SQLException
        when(rs.getObject("bucket", OffsetDateTime.class)).thenReturn(bucket);
        when(rs.getBigDecimal("open")).thenReturn(null);
        assertThatThrownBy(() -> mapper.mapRow(rs, 1))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("open");

        verify(jdbcTemplate).query(anyString(), any(RowMapper.class), eq("BTC_USDT"), eq(10));
    }

    @Test
    @DisplayName("findKlines without startTime returns single row directly without reversal")
    void findKlinesWithoutStartTimeSingleRowReturnsDirectly() {
        Symbol symbol = Symbol.of("BTC_USDT");
        KlineResponse single = sampleKline(Instant.parse("2026-11-01T00:01:00Z"));
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), eq("BTC_USDT"), eq(10)))
                .thenReturn(List.of(single));

        List<KlineResponse> result =
                repository.findKlines(symbol, CandleInterval.ONE_MINUTE, null, null, 10);

        assertThat(result).containsExactly(single);
    }

    private static KlineResponse sampleKline(Instant openTime) {
        return KlineResponse.of(
                CandleInterval.ONE_MINUTE,
                openTime,
                new BigDecimal("30000.00000000"),
                new BigDecimal("31000.00000000"),
                new BigDecimal("29500.00000000"),
                new BigDecimal("30500.00000000"),
                new BigDecimal("1.00000000"),
                new BigDecimal("30500.00000000"),
                1L);
    }
}
