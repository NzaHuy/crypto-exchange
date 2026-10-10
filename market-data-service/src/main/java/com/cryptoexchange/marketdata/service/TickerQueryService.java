package com.cryptoexchange.marketdata.service;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.ResourceNotFoundException;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.cache.RedisMarketDataCacheService;
import com.cryptoexchange.marketdata.cache.dto.RedisTickerCacheDto;
import com.cryptoexchange.marketdata.client.binance.config.BinanceProperties;
import com.cryptoexchange.marketdata.dto.response.TickerResponse;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Application query service providing 24-hour ticker statistics from Redis cache. */
@Service
public class TickerQueryService {

    private static final Logger log = LoggerFactory.getLogger(TickerQueryService.class);

    private final RedisMarketDataCacheService redisCacheService;
    private final BinanceProperties binanceProperties;
    private volatile CachedSymbols cachedSymbols;

    private record CachedSymbols(List<String> rawConfig, List<Symbol> list, Set<Symbol> set) {}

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

        RedisTickerCacheDto cached =
                redisCacheService
                        .getTicker(symbol)
                        .orElseThrow(
                                () -> {
                                    log.debug("Cache miss for supported symbol '{}'", symbol);
                                    return new ResourceNotFoundException(
                                            ErrorCode.RESOURCE_NOT_FOUND,
                                            "Market data ticker not yet available for symbol '%s'"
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
        List<Symbol> symbols = resolveSymbols().list();
        if (symbols.isEmpty()) {
            return List.of();
        }

        return redisCacheService.getTickers(symbols).stream()
                .map(this::tryMapToResponse)
                .flatMap(Optional::stream)
                .toList();
    }

    private boolean isSymbolSupported(Symbol symbol) {
        return resolveSymbols().set().contains(symbol);
    }

    private CachedSymbols resolveSymbols() {
        List<String> currentRaw = binanceProperties.getSymbols();
        CachedSymbols current = this.cachedSymbols;
        if (current != null && Objects.equals(current.rawConfig(), currentRaw)) {
            return current;
        }

        synchronized (this) {
            current = this.cachedSymbols;
            if (current != null && Objects.equals(current.rawConfig(), currentRaw)) {
                return current;
            }

            if (currentRaw == null || currentRaw.isEmpty()) {
                current = new CachedSymbols(currentRaw, List.of(), Set.of());
            } else {
                List<Symbol> parsed =
                        currentRaw.stream()
                                .map(this::tryParseSymbol)
                                .flatMap(Optional::stream)
                                .distinct()
                                .toList();
                current = new CachedSymbols(currentRaw, parsed, Set.copyOf(parsed));
            }
            this.cachedSymbols = current;
            return current;
        }
    }

    private Optional<Symbol> tryParseSymbol(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        Optional<Symbol> symbol = Symbol.tryParse(raw);
        if (symbol.isEmpty()) {
            log.warn("Ignoring malformed configured symbol '{}'", raw);
        }
        return symbol;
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
