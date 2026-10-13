package com.cryptoexchange.marketdata.service;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.ResourceNotFoundException;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.cache.RedisMarketDataCacheService;
import com.cryptoexchange.marketdata.cache.dto.RedisTickerCacheDto;
import com.cryptoexchange.marketdata.dto.response.TickerResponse;
import com.cryptoexchange.marketdata.exception.ServiceUnavailableException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Application query service providing 24-hour ticker statistics from Redis cache. */
@Service
public class TickerQueryService {

    private static final Logger log = LoggerFactory.getLogger(TickerQueryService.class);

    private final RedisMarketDataCacheService redisCacheService;
    private final SupportedSymbolRegistry supportedSymbolRegistry;

    public TickerQueryService(
            RedisMarketDataCacheService redisCacheService,
            SupportedSymbolRegistry supportedSymbolRegistry) {
        this.redisCacheService =
                Objects.requireNonNull(redisCacheService, "redisCacheService must not be null");
        this.supportedSymbolRegistry =
                Objects.requireNonNull(
                        supportedSymbolRegistry, "supportedSymbolRegistry must not be null");
    }

    /**
     * Retrieves 24h ticker statistics for a single supported trading pair.
     *
     * @param symbol canonical trading pair symbol
     * @return 24h rolling ticker statistics
     * @throws ResourceNotFoundException if symbol is unsupported or cache snapshot is not yet
     *     available
     */
    public TickerResponse getTicker(Symbol symbol) {
        Objects.requireNonNull(symbol, "symbol must not be null");

        supportedSymbolRegistry.validateSupported(symbol);

        RedisTickerCacheDto cached =
                redisCacheService
                        .getTicker(symbol)
                        .orElseThrow(
                                () -> {
                                    log.debug("Cache miss for supported symbol '{}'", symbol);
                                    return new ServiceUnavailableException(
                                            "Market data ticker is initializing for symbol '%s'"
                                                    .formatted(symbol.value()));
                                });

        try {
            return TickerResponse.fromCache(cached);
        } catch (RuntimeException e) {
            log.warn(
                    "Corrupted ticker cache snapshot for requested symbol '{}': {}",
                    symbol.value(),
                    e.getMessage());
            throw new ResourceNotFoundException(
                    ErrorCode.RESOURCE_NOT_FOUND,
                    "Market data ticker data corrupted for symbol '%s'".formatted(symbol.value()));
        }
    }

    /**
     * Retrieves 24h ticker statistics for all supported trading pairs from Redis cache.
     *
     * <p>Queries all configured symbols via multiGet and returns available snapshots. Drops any
     * individually corrupted cache entries gracefully with a warning log.
     *
     * @return list of 24h rolling ticker statistics
     */
    public List<TickerResponse> getAllTickers() {
        List<Symbol> supportedSymbols = supportedSymbolRegistry.getSupportedSymbols();
        if (supportedSymbols.isEmpty()) {
            return List.of();
        }

        return redisCacheService.getTickers(supportedSymbols).stream()
                .map(this::tryMapToResponse)
                .flatMap(Optional::stream)
                .toList();
    }

    private Optional<TickerResponse> tryMapToResponse(RedisTickerCacheDto dto) {
        if (dto == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(TickerResponse.fromCache(dto));
        } catch (RuntimeException e) {
            log.warn(
                    "Dropping corrupted ticker cache snapshot for symbol '{}': {}",
                    dto.symbol(),
                    e.getMessage());
            return Optional.empty();
        }
    }
}
