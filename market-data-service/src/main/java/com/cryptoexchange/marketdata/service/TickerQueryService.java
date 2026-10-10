package com.cryptoexchange.marketdata.service;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.ResourceNotFoundException;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.cache.RedisMarketDataCacheService;
import com.cryptoexchange.marketdata.client.binance.config.BinanceProperties;
import com.cryptoexchange.marketdata.dto.response.TickerResponse;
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
    private final BinanceProperties binanceProperties;

    public TickerQueryService(
            RedisMarketDataCacheService redisCacheService, BinanceProperties binanceProperties) {
        this.redisCacheService =
                Objects.requireNonNull(redisCacheService, "redisCacheService must not be null");
        this.binanceProperties =
                Objects.requireNonNull(binanceProperties, "binanceProperties must not be null");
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

        if (!isSymbolSupported(symbol)) {
            log.debug("Rejecting ticker request for unsupported symbol '{}'", symbol);
            throw new ResourceNotFoundException(
                    ErrorCode.TRADING_PAIR_NOT_FOUND,
                    "Trading pair '%s' is not supported".formatted(symbol.value()));
        }

        return redisCacheService
                .getTicker(symbol)
                .map(TickerResponse::fromCache)
                .orElseThrow(
                        () -> {
                            log.debug("Cache miss for supported symbol '{}'", symbol);
                            return new ResourceNotFoundException(
                                    ErrorCode.RESOURCE_NOT_FOUND,
                                    "Market data ticker not yet available for symbol '%s'"
                                            .formatted(symbol.value()));
                        });
    }

    /**
     * Retrieves 24h ticker statistics for all supported trading pairs from Redis cache.
     *
     * <p>Queries all configured symbols via multiGet and returns available snapshots.
     *
     * @return list of 24h rolling ticker statistics
     */
    public List<TickerResponse> getAllTickers() {
        List<String> configured = binanceProperties.getSymbols();
        if (configured == null || configured.isEmpty()) {
            return List.of();
        }

        List<Symbol> symbols =
                configured.stream()
                        .map(this::tryParseSymbol)
                        .flatMap(Optional::stream)
                        .distinct()
                        .toList();

        if (symbols.isEmpty()) {
            return List.of();
        }

        return redisCacheService.getTickers(symbols).stream()
                .map(TickerResponse::fromCache)
                .toList();
    }

    private boolean isSymbolSupported(Symbol symbol) {
        List<String> configured = binanceProperties.getSymbols();
        if (configured == null || configured.isEmpty()) {
            return false;
        }
        for (String raw : configured) {
            Optional<Symbol> parsed = tryParseSymbol(raw);
            if (parsed.isPresent() && parsed.get().equals(symbol)) {
                return true;
            }
        }
        return false;
    }

    private Optional<Symbol> tryParseSymbol(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        try {
            String normalized = raw.trim().toUpperCase().replace('-', '_');
            return Optional.of(Symbol.of(normalized));
        } catch (IllegalArgumentException e) {
            log.warn("Ignoring malformed configured symbol '{}': {}", raw, e.getMessage());
            return Optional.empty();
        }
    }
}
