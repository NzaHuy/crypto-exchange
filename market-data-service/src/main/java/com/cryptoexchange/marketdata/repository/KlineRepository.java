package com.cryptoexchange.marketdata.repository;

import com.cryptoexchange.common.enums.CandleInterval;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.dto.response.KlineResponse;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * High-performance repository querying historical OHLCV candlesticks from TimescaleDB continuous
 * aggregates ({@code candles_1m} through {@code candles_1d}).
 *
 * <p>Employs raw SQL via {@link JdbcTemplate} per ADR 0018 and ADR 0027 to leverage compound
 * indexes {@code idx_candles_*_symbol_bucket} without ORM overhead.
 */
@Repository
public class KlineRepository {

    private static final Map<CandleInterval, IntervalQueries> QUERIES_BY_INTERVAL =
            buildIntervalQueries();

    private final JdbcTemplate jdbcTemplate;

    public KlineRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate must not be null");
    }

    /**
     * Queries historical candlestick bars for a symbol and interval in chronological {@code ASC}
     * order.
     *
     * <p>When {@code startTime} is provided, rows are queried forward in ascending order up to
     * {@code limit}. When {@code startTime} is {@code null}, rows are queried in descending order
     * using the {@code (symbol, bucket DESC)} index to fetch the most recent {@code limit} candles
     * (optionally bounded by {@code endTime}), then reversed into chronological {@code ASC} order.
     *
     * @param symbol canonical trading pair
     * @param interval candlestick timeframe interval
     * @param startTime optional inclusive lower bound on bucket timestamp
     * @param endTime optional inclusive upper bound on bucket timestamp
     * @param limit positive maximum number of candles to return
     * @return chronological list of KlineResponse ordered oldest-to-newest
     */
    public List<KlineResponse> findKlines(
            Symbol symbol, CandleInterval interval, Instant startTime, Instant endTime, int limit) {
        Objects.requireNonNull(symbol, "symbol must not be null");
        Objects.requireNonNull(interval, "interval must not be null");
        if (limit <= 0) {
            throw new IllegalArgumentException(
                    "limit must be positive (received %d)".formatted(limit));
        }

        IntervalQueries queries = QUERIES_BY_INTERVAL.get(interval);
        String symbolValue = symbol.value();

        if (startTime != null) {
            OffsetDateTime startOdt = OffsetDateTime.ofInstant(startTime, ZoneOffset.UTC);
            if (endTime != null) {
                OffsetDateTime endOdt = OffsetDateTime.ofInstant(endTime, ZoneOffset.UTC);
                return jdbcTemplate.query(
                        queries.ascRange(),
                        queries.rowMapper(),
                        symbolValue,
                        startOdt,
                        endOdt,
                        limit);
            }
            return jdbcTemplate.query(
                    queries.ascFromStart(), queries.rowMapper(), symbolValue, startOdt, limit);
        }

        List<KlineResponse> descRows;
        if (endTime != null) {
            OffsetDateTime endOdt = OffsetDateTime.ofInstant(endTime, ZoneOffset.UTC);
            descRows =
                    jdbcTemplate.query(
                            queries.descUntilEnd(),
                            queries.rowMapper(),
                            symbolValue,
                            endOdt,
                            limit);
        } else {
            descRows =
                    jdbcTemplate.query(
                            queries.descLatest(), queries.rowMapper(), symbolValue, limit);
        }

        if (descRows.size() <= 1) {
            return descRows;
        }
        List<KlineResponse> ascRows = new ArrayList<>(descRows);
        Collections.reverse(ascRows);
        return List.copyOf(ascRows);
    }

    private static Map<CandleInterval, IntervalQueries> buildIntervalQueries() {
        EnumMap<CandleInterval, IntervalQueries> map = new EnumMap<>(CandleInterval.class);
        for (CandleInterval interval : CandleInterval.values()) {
            String viewName = resolveViewName(interval);
            String selectPrefix =
                    "SELECT bucket, open, high, low, close, volume, quote_volume, trade_count FROM "
                            + viewName
                            + " WHERE symbol = ? ";
            map.put(
                    interval,
                    new IntervalQueries(
                            selectPrefix + "AND bucket >= ? ORDER BY bucket ASC LIMIT ?",
                            selectPrefix
                                    + "AND bucket >= ? AND bucket <= ? ORDER BY bucket ASC LIMIT ?",
                            selectPrefix + "ORDER BY bucket DESC LIMIT ?",
                            selectPrefix + "AND bucket <= ? ORDER BY bucket DESC LIMIT ?",
                            new KlineRowMapper(interval)));
        }
        return Map.copyOf(map);
    }

    private static String resolveViewName(CandleInterval interval) {
        return switch (interval) {
            case ONE_MINUTE -> "candles_1m";
            case FIVE_MINUTES -> "candles_5m";
            case FIFTEEN_MINUTES -> "candles_15m";
            case ONE_HOUR -> "candles_1h";
            case FOUR_HOURS -> "candles_4h";
            case ONE_DAY -> "candles_1d";
        };
    }

    private record IntervalQueries(
            String ascFromStart,
            String ascRange,
            String descLatest,
            String descUntilEnd,
            RowMapper<KlineResponse> rowMapper) {}

    private static final class KlineRowMapper implements RowMapper<KlineResponse> {

        private final CandleInterval interval;

        private KlineRowMapper(CandleInterval interval) {
            this.interval = interval;
        }

        @Override
        public KlineResponse mapRow(ResultSet rs, int rowNum) throws SQLException {
            OffsetDateTime bucketOdt = rs.getObject("bucket", OffsetDateTime.class);
            if (bucketOdt == null) {
                throw new SQLException("Continuous aggregate column 'bucket' must not be null");
            }
            BigDecimal open = requireBigDecimal(rs, "open");
            BigDecimal high = requireBigDecimal(rs, "high");
            BigDecimal low = requireBigDecimal(rs, "low");
            BigDecimal close = requireBigDecimal(rs, "close");
            BigDecimal volume = requireBigDecimal(rs, "volume");
            BigDecimal quoteVolume = requireBigDecimal(rs, "quote_volume");
            long tradeCount = rs.getLong("trade_count");

            return KlineResponse.of(
                    interval,
                    bucketOdt.toInstant(),
                    open,
                    high,
                    low,
                    close,
                    volume,
                    quoteVolume,
                    tradeCount);
        }

        private static BigDecimal requireBigDecimal(ResultSet rs, String column)
                throws SQLException {
            BigDecimal value = rs.getBigDecimal(column);
            if (value == null) {
                throw new SQLException(
                        "Continuous aggregate column '%s' must not be null".formatted(column));
            }
            return value;
        }
    }
}
