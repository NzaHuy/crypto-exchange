package com.cryptoexchange.marketdata.service;

import com.cryptoexchange.common.enums.CandleInterval;
import com.cryptoexchange.common.exception.ResourceNotFoundException;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.dto.response.KlineResponse;
import com.cryptoexchange.marketdata.repository.KlineRepository;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Application query service providing historical candlestick (OHLCV / Kline) bars from TimescaleDB
 * continuous aggregates.
 */
@Service
public class KlineQueryService {

    private static final Logger log = LoggerFactory.getLogger(KlineQueryService.class);

    public static final int DEFAULT_LIMIT = 500;
    public static final int MIN_LIMIT = 1;
    public static final int MAX_LIMIT = 1000;

    private final KlineRepository klineRepository;
    private final SupportedSymbolRegistry supportedSymbolRegistry;

    public KlineQueryService(
            KlineRepository klineRepository, SupportedSymbolRegistry supportedSymbolRegistry) {
        this.klineRepository =
                Objects.requireNonNull(klineRepository, "klineRepository must not be null");
        this.supportedSymbolRegistry =
                Objects.requireNonNull(
                        supportedSymbolRegistry, "supportedSymbolRegistry must not be null");
    }

    /**
     * Retrieves historical candlesticks for a supported trading pair and timeframe interval.
     *
     * @param symbol canonical trading pair symbol
     * @param interval candlestick timeframe interval
     * @param startTimeMs optional inclusive start timestamp in epoch milliseconds
     * @param endTimeMs optional inclusive end timestamp in epoch milliseconds
     * @param limit maximum number of candles to return (1 to 1000)
     * @return chronological list of Binance-compatible KlineResponse bars
     * @throws ResourceNotFoundException if symbol is unsupported
     * @throws IllegalArgumentException if limit or time bounds are invalid
     */
    public List<KlineResponse> getKlines(
            Symbol symbol, CandleInterval interval, Long startTimeMs, Long endTimeMs, int limit) {
        Objects.requireNonNull(symbol, "symbol must not be null");
        Objects.requireNonNull(interval, "interval must not be null");

        supportedSymbolRegistry.validateSupported(symbol);

        if (limit < MIN_LIMIT || limit > MAX_LIMIT) {
            log.debug(
                    "Rejecting klines request with invalid limit {}: must be between {} and {}",
                    limit,
                    MIN_LIMIT,
                    MAX_LIMIT);
            throw new IllegalArgumentException(
                    "Query parameter 'limit' must be between %d and %d (received %d)"
                            .formatted(MIN_LIMIT, MAX_LIMIT, limit));
        }

        Instant startInstant = parseOptionalTimestamp("startTime", startTimeMs);
        Instant endInstant = parseOptionalTimestamp("endTime", endTimeMs);
        if (startInstant != null && endInstant != null && startInstant.isAfter(endInstant)) {
            throw new IllegalArgumentException(
                    "Query parameter 'startTime' (%d) must be less than or equal to 'endTime' (%d)"
                            .formatted(startTimeMs, endTimeMs));
        }

        return klineRepository.findKlines(symbol, interval, startInstant, endInstant, limit);
    }

    private static Instant parseOptionalTimestamp(String paramName, Long epochMs) {
        if (epochMs == null) {
            return null;
        }
        if (epochMs < 0L) {
            throw new IllegalArgumentException(
                    "Query parameter '%s' must be non-negative (received %d)"
                            .formatted(paramName, epochMs));
        }
        return Instant.ofEpochMilli(epochMs);
    }
}
