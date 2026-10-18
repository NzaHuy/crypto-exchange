package com.cryptoexchange.marketdata.service;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.ResourceNotFoundException;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.client.binance.config.BinanceProperties;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Central registry managing platform-supported trading pairs for the Market Data Service.
 *
 * <p>Consolidates symbol normalization, format validation, and supported trading pair lookup to
 * prevent logic duplication across query services and decouple domain services from external
 * provider adapters.
 */
@Service
public class SupportedSymbolRegistry {

    private static final Logger log = LoggerFactory.getLogger(SupportedSymbolRegistry.class);

    private final List<Symbol> supportedSymbols;
    private final Set<Symbol> supportedSymbolsSet;

    public SupportedSymbolRegistry(BinanceProperties binanceProperties) {
        Objects.requireNonNull(binanceProperties, "binanceProperties must not be null");

        List<String> raw = binanceProperties.getSymbols();
        if (raw == null || raw.isEmpty()) {
            this.supportedSymbols = List.of();
            this.supportedSymbolsSet = Set.of();
        } else {
            List<Symbol> parsed =
                    raw.stream()
                            .map(SupportedSymbolRegistry::tryParseSymbol)
                            .flatMap(Optional::stream)
                            .distinct()
                            .toList();
            this.supportedSymbols = parsed;
            this.supportedSymbolsSet = Set.copyOf(parsed);
        }
    }

    /**
     * Checks whether the given trading pair symbol is supported.
     *
     * @param symbol trading pair symbol to check
     * @return true if supported, false otherwise
     */
    public boolean isSupported(Symbol symbol) {
        if (symbol == null) {
            return false;
        }
        return supportedSymbolsSet.contains(symbol);
    }

    /**
     * Validates that the symbol is non-null and currently supported.
     *
     * @param symbol trading pair symbol to validate
     * @throws NullPointerException if symbol is null
     * @throws ResourceNotFoundException if symbol is not supported
     */
    public void validateSupported(Symbol symbol) {
        Objects.requireNonNull(symbol, "symbol must not be null");
        if (!isSupported(symbol)) {
            log.debug("Rejecting request for unsupported symbol '{}'", symbol);
            throw new ResourceNotFoundException(
                    ErrorCode.TRADING_PAIR_NOT_FOUND,
                    "Trading pair '%s' is not supported".formatted(symbol.value()));
        }
    }

    /**
     * Returns an unmodifiable list of all configured supported symbols in deterministic order.
     *
     * @return unmodifiable list of supported symbols
     */
    public List<Symbol> getSupportedSymbols() {
        return List.copyOf(supportedSymbols);
    }

    /**
     * Returns an unmodifiable set of all configured supported symbols for O(1) membership lookups.
     *
     * @return unmodifiable set of supported symbols
     */
    public Set<Symbol> getSupportedSymbolSet() {
        return Set.copyOf(supportedSymbolsSet);
    }

    private static Optional<Symbol> tryParseSymbol(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        Optional<Symbol> symbol = Symbol.tryParse(raw);
        if (symbol.isEmpty()) {
            log.warn("Ignoring malformed configured symbol '{}'", raw);
        }
        return symbol;
    }
}
