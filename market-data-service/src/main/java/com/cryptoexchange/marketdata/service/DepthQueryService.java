package com.cryptoexchange.marketdata.service;

import com.cryptoexchange.common.exception.ResourceNotFoundException;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.cache.RedisMarketDataCacheService;
import com.cryptoexchange.marketdata.cache.dto.RedisOrderBookCacheDto;
import com.cryptoexchange.marketdata.dto.response.DepthResponse;
import com.cryptoexchange.marketdata.exception.ServiceUnavailableException;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Application query service providing L2 Order Book Depth snapshots from Redis cache. */
@Service
public class DepthQueryService {

    private static final Logger log = LoggerFactory.getLogger(DepthQueryService.class);

    public static final int DEFAULT_LIMIT = 20;
    public static final int MIN_LIMIT = 1;
    public static final int MAX_LIMIT = 20;

    private final RedisMarketDataCacheService redisCacheService;
    private final SupportedSymbolRegistry supportedSymbolRegistry;

    public DepthQueryService(
            RedisMarketDataCacheService redisCacheService,
            SupportedSymbolRegistry supportedSymbolRegistry) {
        this.redisCacheService =
                Objects.requireNonNull(redisCacheService, "redisCacheService must not be null");
        this.supportedSymbolRegistry =
                Objects.requireNonNull(
                        supportedSymbolRegistry, "supportedSymbolRegistry must not be null");
    }

    /**
     * Retrieves an L2 order book depth snapshot for a supported trading pair.
     *
     * @param symbol canonical trading pair symbol
     * @param limit maximum number of price levels to return per side (1 to 20)
     * @return sliced L2 depth snapshot with bids, asks, and lastUpdateId
     * @throws ResourceNotFoundException if symbol is unsupported
     * @throws IllegalArgumentException if limit is outside allowed bounds
     * @throws ServiceUnavailableException if depth snapshot is not yet cached in Redis
     */
    public DepthResponse getDepth(Symbol symbol, int limit) {
        Objects.requireNonNull(symbol, "symbol must not be null");

        supportedSymbolRegistry.validateSupported(symbol);

        if (limit < MIN_LIMIT || limit > MAX_LIMIT) {
            log.debug(
                    "Rejecting depth request with invalid limit {}: must be between {} and {}",
                    limit,
                    MIN_LIMIT,
                    MAX_LIMIT);
            throw new IllegalArgumentException(
                    "Query parameter 'limit' must be between %d and %d (received %d)"
                            .formatted(MIN_LIMIT, MAX_LIMIT, limit));
        }

        RedisOrderBookCacheDto cached =
                redisCacheService
                        .getDepth(symbol)
                        .orElseThrow(
                                () -> {
                                    log.debug("Depth cache miss for supported symbol '{}'", symbol);
                                    return new ServiceUnavailableException(
                                            "Market data depth is initializing for symbol '%s'"
                                                    .formatted(symbol.value()));
                                });

        List<List<String>> bids = sliceLevels(cached.bids(), limit);
        List<List<String>> asks = sliceLevels(cached.asks(), limit);
        return new DepthResponse(bids, asks, cached.lastUpdateId());
    }

    private static List<List<String>> sliceLevels(List<List<String>> levels, int limit) {
        if (levels.size() <= limit) {
            return levels;
        }
        return levels.subList(0, limit);
    }
}
