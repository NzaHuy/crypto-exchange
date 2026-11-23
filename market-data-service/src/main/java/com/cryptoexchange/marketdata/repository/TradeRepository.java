package com.cryptoexchange.marketdata.repository;

import com.cryptoexchange.common.enums.CandleInterval;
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
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * High-performance repository querying historical executed trades from TimescaleDB hypertable.
 *
 * <p>Employs raw SQL via {@link JdbcTemplate} per ADR 0018 to bypass Hibernate entity lifecycle
 * overhead and directly traverse TimescaleDB time-series index {@code
 * idx_trades_symbol_executed_at}.
 */
@Repository
public class TradeRepository {

    private static final Logger log = LoggerFactory.getLogger(TradeRepository.class);

    public static final List<String> ALL_CONTINUOUS_AGGREGATE_VIEWS =
            Arrays.stream(CandleInterval.values())
                    .map(interval -> "candles_" + interval.getCode())
                    .toList();

    /** Alias for {@link #ALL_CONTINUOUS_AGGREGATE_VIEWS} for backward compatibility. */
    public static final List<String> ALL_CAGG_VIEWS = ALL_CONTINUOUS_AGGREGATE_VIEWS;

    private static final String SELECT_RECENT_TRADES_SQL =
            """
            SELECT trade_id, trade_sequence, symbol, price, quantity, quote_quantity, maker_side, executed_at
            FROM trades
            WHERE symbol = ?
            ORDER BY executed_at DESC, trade_sequence DESC
            LIMIT ?
            """;

    private static final String SELECT_MIN_EXECUTED_AT_SQL =
            "SELECT MIN(executed_at) FROM trades WHERE symbol = ?";

    private static final String BATCH_INSERT_TRADES_SQL =
            """
            INSERT INTO trades (executed_at, trade_id, trade_sequence, symbol, price, quantity, quote_quantity, maker_side)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (executed_at, trade_id, symbol) DO NOTHING
            """;

    private static final String REFRESH_CONTINUOUS_AGGREGATE_SQL =
            "CALL refresh_continuous_aggregate(?::regclass, ?::timestamptz, ?::timestamptz)";

    private static final TradeRowMapper ROW_MAPPER = new TradeRowMapper();

    private final JdbcTemplate jdbcTemplate;

    public TradeRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate must not be null");
    }

    /**
     * Queries recent public executed trades for a given symbol.
     *
     * @param symbol canonical trading pair
     * @param limit maximum number of rows to retrieve
     * @return list of matching TradeResponse ordered by executed_at DESC, trade_sequence DESC
     */
    public List<TradeResponse> findRecentTrades(Symbol symbol, int limit) {
        Objects.requireNonNull(symbol, "symbol must not be null");
        return jdbcTemplate.query(SELECT_RECENT_TRADES_SQL, ROW_MAPPER, symbol.value(), limit);
    }

    /**
     * Finds the timestamp of the oldest trade recorded for a given symbol.
     *
     * @param symbol canonical trading pair
     * @return Optional containing the oldest trade Instant, or empty if no trades exist
     */
    public Optional<Instant> findOldestTradeTime(Symbol symbol) {
        Objects.requireNonNull(symbol, "symbol must not be null");
        OffsetDateTime minTime =
                jdbcTemplate.queryForObject(
                        SELECT_MIN_EXECUTED_AT_SQL, OffsetDateTime.class, symbol.value());
        return Optional.ofNullable(minTime).map(OffsetDateTime::toInstant);
    }

    /**
     * Batch inserts a list of synthetic trades into the trades hypertable. Skips existing
     * duplicates via ON CONFLICT DO NOTHING.
     *
     * @param trades list of synthetic trades to insert
     * @return number of affected rows
     */
    public int batchInsertTrades(List<SyntheticTrade> trades) {
        if (trades == null || trades.isEmpty()) {
            return 0;
        }

        int[] updateCounts =
                jdbcTemplate.batchUpdate(
                        BATCH_INSERT_TRADES_SQL,
                        new BatchPreparedStatementSetter() {
                            @Override
                            public void setValues(PreparedStatement ps, int i) throws SQLException {
                                SyntheticTrade trade = trades.get(i);
                                ps.setObject(
                                        1,
                                        OffsetDateTime.ofInstant(
                                                trade.executedAt(), ZoneOffset.UTC));
                                ps.setObject(2, trade.tradeId());
                                ps.setLong(3, trade.tradeSequence());
                                ps.setString(4, trade.symbol().value());
                                ps.setBigDecimal(5, trade.price());
                                ps.setBigDecimal(6, trade.quantity());
                                ps.setBigDecimal(7, trade.quoteQuantity());
                                ps.setString(8, trade.makerSide().name());
                            }

                            @Override
                            public int getBatchSize() {
                                return trades.size();
                            }
                        });

        int totalInserted = 0;
        for (int count : updateCounts) {
            if (count > 0) {
                totalInserted += count;
            }
        }
        return totalInserted;
    }

    /**
     * Triggers manual continuous aggregate materialization for a historical time window.
     *
     * @param viewName continuous aggregate view name (e.g. candles_1m)
     * @param from start of the historical window (inclusive)
     * @param to end of the historical window (exclusive)
     */
    public void refreshContinuousAggregate(String viewName, Instant from, Instant to) {
        Objects.requireNonNull(viewName, "viewName must not be null");
        Objects.requireNonNull(from, "from must not be null");
        Objects.requireNonNull(to, "to must not be null");

        OffsetDateTime fromOdt = OffsetDateTime.ofInstant(from, ZoneOffset.UTC);
        OffsetDateTime toOdt = OffsetDateTime.ofInstant(to, ZoneOffset.UTC);
        jdbcTemplate.update(
                REFRESH_CONTINUOUS_AGGREGATE_SQL, viewName, fromOdt.toString(), toOdt.toString());
    }

    /**
     * Refreshes all continuous aggregate views across all supported timeframes for a given window.
     * Iterates through all views and executes each refresh within an isolated try-catch block,
     * ensuring that a failure in one view does not abort the remaining views.
     *
     * @param from start of the historical window (inclusive)
     * @param to end of the historical window (exclusive)
     */
    public void refreshAllContinuousAggregates(Instant from, Instant to) {
        Objects.requireNonNull(from, "from must not be null");
        Objects.requireNonNull(to, "to must not be null");

        for (String viewName : ALL_CONTINUOUS_AGGREGATE_VIEWS) {
            try {
                refreshContinuousAggregate(viewName, from, to);
                log.debug(
                        "Successfully refreshed continuous aggregate view {} from {} to {}",
                        viewName,
                        from,
                        to);
            } catch (Exception ex) {
                log.warn(
                        "Failed to refresh continuous aggregate view {} for window [{} - {}]: {}",
                        viewName,
                        from,
                        to,
                        ex.getMessage(),
                        ex);
            }
        }
    }

    private static final class TradeRowMapper implements RowMapper<TradeResponse> {
        @Override
        public TradeResponse mapRow(ResultSet rs, int rowNum) throws SQLException {
            UUID tradeId = rs.getObject("trade_id", UUID.class);
            long sequence = rs.getLong("trade_sequence");
            String symbolStr = rs.getString("symbol");
            if (symbolStr == null) {
                throw new SQLException("trades table column 'symbol' must not be null");
            }
            Symbol symbol = Symbol.of(symbolStr);
            BigDecimal price = rs.getBigDecimal("price");
            BigDecimal quantity = rs.getBigDecimal("quantity");
            BigDecimal quoteQuantity = rs.getBigDecimal("quote_quantity");
            String rawMakerSide = rs.getString("maker_side");
            if (rawMakerSide == null) {
                throw new SQLException("trades table column 'maker_side' must not be null");
            }
            OrderSide makerSide = OrderSide.valueOf(rawMakerSide.trim().toUpperCase(Locale.ROOT));

            OffsetDateTime executedAtOdt = rs.getObject("executed_at", OffsetDateTime.class);
            if (executedAtOdt == null) {
                throw new SQLException("trades table column 'executed_at' must not be null");
            }
            Instant executedAt = executedAtOdt.toInstant();

            return TradeResponse.of(
                    tradeId,
                    sequence,
                    symbol,
                    price,
                    quantity,
                    quoteQuantity,
                    executedAt,
                    makerSide);
        }
    }
}
