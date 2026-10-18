package com.cryptoexchange.marketdata.repository;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.dto.response.TradeResponse;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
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

    private static final String SELECT_RECENT_TRADES_SQL =
            """
            SELECT trade_id, trade_sequence, symbol, price, quantity, quote_quantity, maker_side, executed_at
            FROM trades
            WHERE symbol = ?
            ORDER BY executed_at DESC, trade_sequence DESC
            LIMIT ?
            """;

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

            java.time.OffsetDateTime executedAtOdt =
                    rs.getObject("executed_at", java.time.OffsetDateTime.class);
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
