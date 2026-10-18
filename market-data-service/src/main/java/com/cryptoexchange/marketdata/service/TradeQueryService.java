package com.cryptoexchange.marketdata.service;

import com.cryptoexchange.common.exception.ResourceNotFoundException;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.dto.response.TradeResponse;
import com.cryptoexchange.marketdata.repository.TradeRepository;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Application query service providing recent executed public trades from TimescaleDB hypertable.
 */
@Service
public class TradeQueryService {

    private static final Logger log = LoggerFactory.getLogger(TradeQueryService.class);

    public static final int DEFAULT_LIMIT = 50;
    public static final int MIN_LIMIT = 1;
    public static final int MAX_LIMIT = 500;

    private final TradeRepository tradeRepository;
    private final SupportedSymbolRegistry supportedSymbolRegistry;

    public TradeQueryService(
            TradeRepository tradeRepository, SupportedSymbolRegistry supportedSymbolRegistry) {
        this.tradeRepository =
                Objects.requireNonNull(tradeRepository, "tradeRepository must not be null");
        this.supportedSymbolRegistry =
                Objects.requireNonNull(
                        supportedSymbolRegistry, "supportedSymbolRegistry must not be null");
    }

    /**
     * Retrieves recent executed public trades for a single supported trading pair.
     *
     * @param symbol canonical trading pair symbol
     * @param limit maximum number of trades to return (1 to 500)
     * @return list of recent trade records
     * @throws ResourceNotFoundException if symbol is unsupported
     * @throws IllegalArgumentException if limit is out of allowed bounds
     */
    public List<TradeResponse> getRecentTrades(Symbol symbol, int limit) {
        Objects.requireNonNull(symbol, "symbol must not be null");

        supportedSymbolRegistry.validateSupported(symbol);

        if (limit < MIN_LIMIT || limit > MAX_LIMIT) {
            log.debug(
                    "Rejecting recent trades request with invalid limit {}: must be between {} and"
                            + " {}",
                    limit,
                    MIN_LIMIT,
                    MAX_LIMIT);
            throw new IllegalArgumentException(
                    "Query parameter 'limit' must be between %d and %d (received %d)"
                            .formatted(MIN_LIMIT, MAX_LIMIT, limit));
        }

        return tradeRepository.findRecentTrades(symbol, limit);
    }
}
