package com.cryptoexchange.marketdata.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.dto.response.TradeResponse;
import com.cryptoexchange.marketdata.seeder.model.SyntheticTrade;
import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class TradeRepositoryTest {

    private JdbcTemplate jdbcTemplate;
    private TradeRepository repository;

    @BeforeEach
    void setUp() {
        jdbcTemplate = mock(JdbcTemplate.class);
        repository = new TradeRepository(jdbcTemplate);
    }

    @Test
    @DisplayName("Constructor should reject null JdbcTemplate")
    void constructorShouldRejectNull() {
        assertThatThrownBy(() -> new TradeRepository(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("jdbcTemplate must not be null");
    }

    @Test
    @DisplayName("findRecentTrades should execute query and return trade responses")
    void findRecentTradesShouldExecuteQuery() {
        Symbol symbol = Symbol.of("BTC_USDT");
        List<TradeResponse> expected = List.of();
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), eq("BTC_USDT"), eq(50)))
                .thenReturn(expected);

        List<TradeResponse> result = repository.findRecentTrades(symbol, 50);

        assertThat(result).isSameAs(expected);
        verify(jdbcTemplate).query(anyString(), any(RowMapper.class), eq("BTC_USDT"), eq(50));
    }

    @Test
    @DisplayName("findRecentTrades should reject null symbol")
    void findRecentTradesShouldRejectNullSymbol() {
        assertThatThrownBy(() -> repository.findRecentTrades(null, 50))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("symbol must not be null");
    }

    @Test
    @DisplayName("findOldestTradeTime should return Instant when timestamp exists")
    void findOldestTradeTimeShouldReturnInstant() {
        Symbol symbol = Symbol.of("BTC_USDT");
        OffsetDateTime nowOdt = OffsetDateTime.now(ZoneOffset.UTC);
        when(jdbcTemplate.queryForObject(anyString(), eq(OffsetDateTime.class), eq("BTC_USDT")))
                .thenReturn(nowOdt);

        Optional<Instant> result = repository.findOldestTradeTime(symbol);

        assertThat(result).contains(nowOdt.toInstant());
    }

    @Test
    @DisplayName("findOldestTradeTime should return empty when no trades exist")
    void findOldestTradeTimeShouldReturnEmpty() {
        Symbol symbol = Symbol.of("BTC_USDT");
        when(jdbcTemplate.queryForObject(anyString(), eq(OffsetDateTime.class), eq("BTC_USDT")))
                .thenReturn(null);

        Optional<Instant> result = repository.findOldestTradeTime(symbol);

        assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("findOldestTradeTime should reject null symbol")
    void findOldestTradeTimeShouldRejectNullSymbol() {
        assertThatThrownBy(() -> repository.findOldestTradeTime(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("symbol must not be null");
    }

    @Test
    @DisplayName("batchInsertTrades should return 0 for null or empty list")
    void batchInsertTradesShouldReturnZeroForEmpty() {
        assertThat(repository.batchInsertTrades(null)).isZero();
        assertThat(repository.batchInsertTrades(List.of())).isZero();
    }

    @Test
    @DisplayName(
            "batchInsertTrades should invoke jdbcTemplate.batchUpdate and configure PreparedStatement correctly")
    void batchInsertTradesShouldInvokeBatchUpdate() throws SQLException {
        Symbol symbol = Symbol.of("BTC_USDT");
        Instant now = Instant.now();
        UUID tradeId = UUID.randomUUID();
        SyntheticTrade trade =
                new SyntheticTrade(
                        now,
                        tradeId,
                        1001L,
                        symbol,
                        new BigDecimal("30000.00"),
                        new BigDecimal("1.50000000"),
                        new BigDecimal("45000.00000000"),
                        OrderSide.BUY);

        ArgumentCaptor<BatchPreparedStatementSetter> setterCaptor =
                ArgumentCaptor.forClass(BatchPreparedStatementSetter.class);
        when(jdbcTemplate.batchUpdate(anyString(), setterCaptor.capture()))
                .thenReturn(new int[] {1});

        int inserted = repository.batchInsertTrades(List.of(trade));

        assertThat(inserted).isEqualTo(1);
        BatchPreparedStatementSetter setter = setterCaptor.getValue();
        assertThat(setter.getBatchSize()).isEqualTo(1);

        PreparedStatement ps = mock(PreparedStatement.class);
        setter.setValues(ps, 0);

        verify(ps).setObject(eq(1), any(OffsetDateTime.class));
        verify(ps).setObject(eq(2), eq(tradeId));
        verify(ps).setLong(eq(3), eq(1001L));
        verify(ps).setString(eq(4), eq("BTC_USDT"));
        verify(ps).setBigDecimal(eq(5), eq(new BigDecimal("30000.00")));
        verify(ps).setBigDecimal(eq(6), eq(new BigDecimal("1.50000000")));
        verify(ps).setBigDecimal(eq(7), eq(new BigDecimal("45000.00000000")));
        verify(ps).setString(eq(8), eq("BUY"));
    }

    @Test
    @DisplayName("refreshContinuousAggregate should call stored procedure with ISO-8601 strings")
    void refreshContinuousAggregateShouldCallProcedure() {
        Instant from = Instant.parse("2026-11-01T00:00:00Z");
        Instant to = Instant.parse("2026-11-02T00:00:00Z");

        repository.refreshContinuousAggregate("candles_1m", from, to);

        verify(jdbcTemplate)
                .update(
                        eq(
                                "CALL refresh_continuous_aggregate(?::regclass, ?::timestamptz, ?::timestamptz)"),
                        eq("candles_1m"),
                        eq("2026-11-01T00:00Z"),
                        eq("2026-11-02T00:00Z"));
    }

    @Test
    @DisplayName("refreshContinuousAggregate should reject null arguments")
    void refreshContinuousAggregateShouldRejectNulls() {
        Instant now = Instant.now();
        assertThatThrownBy(() -> repository.refreshContinuousAggregate(null, now, now))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> repository.refreshContinuousAggregate("candles_1m", null, now))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> repository.refreshContinuousAggregate("candles_1m", now, null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName(
            "refreshAllContinuousAggregates should refresh all 6 supported continuous aggregate views")
    void refreshAllContinuousAggregatesShouldRefreshAllViews() {
        Instant from = Instant.parse("2026-11-01T00:00:00Z");
        Instant to = Instant.parse("2026-11-02T00:00:00Z");

        repository.refreshAllContinuousAggregates(from, to);

        for (String viewName : TradeRepository.ALL_CONTINUOUS_AGGREGATE_VIEWS) {
            verify(jdbcTemplate)
                    .update(
                            eq(
                                    "CALL refresh_continuous_aggregate(?::regclass, ?::timestamptz, ?::timestamptz)"),
                            eq(viewName),
                            eq("2026-11-01T00:00Z"),
                            eq("2026-11-02T00:00Z"));
        }
    }

    @Test
    @DisplayName("refreshAllContinuousAggregates should reject null arguments")
    void refreshAllContinuousAggregatesShouldRejectNulls() {
        Instant now = Instant.now();
        assertThatThrownBy(() -> repository.refreshAllContinuousAggregates(null, now))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> repository.refreshAllContinuousAggregates(now, null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName(
            "refreshAllContinuousAggregates should continue refreshing other views when one fails")
    void refreshAllContinuousAggregatesShouldIsolateFailures() {
        Instant from = Instant.parse("2026-11-01T00:00:00Z");
        Instant to = Instant.parse("2026-11-02T00:00:00Z");

        when(jdbcTemplate.update(anyString(), eq("candles_5m"), anyString(), anyString()))
                .thenThrow(new DataRetrievalFailureException("Simulated CAGG failure"));

        assertDoesNotThrow(() -> repository.refreshAllContinuousAggregates(from, to));

        // Verify remaining views were still invoked
        verify(jdbcTemplate).update(anyString(), eq("candles_1m"), anyString(), anyString());
        verify(jdbcTemplate).update(anyString(), eq("candles_15m"), anyString(), anyString());
        verify(jdbcTemplate).update(anyString(), eq("candles_1h"), anyString(), anyString());
        verify(jdbcTemplate).update(anyString(), eq("candles_4h"), anyString(), anyString());
        verify(jdbcTemplate).update(anyString(), eq("candles_1d"), anyString(), anyString());
    }

    @Test
    @DisplayName("TradeRowMapper should map valid ResultSet to TradeResponse")
    void tradeRowMapperShouldMapValidResultSet() throws Exception {
        UUID tradeId = UUID.randomUUID();
        OffsetDateTime executedAt = OffsetDateTime.now(ZoneOffset.UTC);

        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("trade_id", UUID.class)).thenReturn(tradeId);
        when(rs.getLong("trade_sequence")).thenReturn(42L);
        when(rs.getString("symbol")).thenReturn("BTC_USDT");
        when(rs.getBigDecimal("price")).thenReturn(new BigDecimal("35000.00"));
        when(rs.getBigDecimal("quantity")).thenReturn(new BigDecimal("2.00000000"));
        when(rs.getBigDecimal("quote_quantity")).thenReturn(new BigDecimal("70000.00000000"));
        when(rs.getString("maker_side")).thenReturn("BUY");
        when(rs.getObject("executed_at", OffsetDateTime.class)).thenReturn(executedAt);

        // Access ROW_MAPPER via findRecentTrades invocation
        ArgumentCaptor<RowMapper<TradeResponse>> captor = ArgumentCaptor.forClass(RowMapper.class);
        when(jdbcTemplate.query(anyString(), captor.capture(), anyString(), any(Integer.class)))
                .thenReturn(List.of());

        repository.findRecentTrades(Symbol.of("BTC_USDT"), 10);
        RowMapper<TradeResponse> mapper = captor.getValue();

        TradeResponse response = mapper.mapRow(rs, 1);

        assertThat(response).isNotNull();
        assertThat(response.id()).isEqualTo(tradeId);
        assertThat(response.sequence()).isEqualTo(42L);
        assertThat(response.symbol()).isEqualTo(Symbol.of("BTC_USDT"));
        assertThat(response.price()).isEqualByComparingTo("35000.00");
        assertThat(response.quantity()).isEqualByComparingTo("2.00000000");
        assertThat(response.quoteQuantity()).isEqualByComparingTo("70000.00000000");
        assertThat(response.makerSide()).isEqualTo(OrderSide.BUY);
        assertThat(response.executedAt()).isEqualTo(executedAt.toInstant());
    }

    @Test
    @DisplayName("TradeRowMapper should throw SQLException when mandatory columns are null")
    void tradeRowMapperShouldThrowOnNullColumns() throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("trade_id", UUID.class)).thenReturn(UUID.randomUUID());
        when(rs.getLong("trade_sequence")).thenReturn(1L);

        ArgumentCaptor<RowMapper<TradeResponse>> captor = ArgumentCaptor.forClass(RowMapper.class);
        when(jdbcTemplate.query(anyString(), captor.capture(), anyString(), any(Integer.class)))
                .thenReturn(List.of());
        repository.findRecentTrades(Symbol.of("BTC_USDT"), 10);
        RowMapper<TradeResponse> mapper = captor.getValue();

        // null symbol
        when(rs.getString("symbol")).thenReturn(null);
        assertThatThrownBy(() -> mapper.mapRow(rs, 1))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("column 'symbol' must not be null");

        // null maker_side
        when(rs.getString("symbol")).thenReturn("BTC_USDT");
        when(rs.getString("maker_side")).thenReturn(null);
        assertThatThrownBy(() -> mapper.mapRow(rs, 1))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("column 'maker_side' must not be null");

        // null executed_at
        when(rs.getString("maker_side")).thenReturn("BUY");
        when(rs.getObject("executed_at", OffsetDateTime.class)).thenReturn(null);
        assertThatThrownBy(() -> mapper.mapRow(rs, 1))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("column 'executed_at' must not be null");
    }
}
