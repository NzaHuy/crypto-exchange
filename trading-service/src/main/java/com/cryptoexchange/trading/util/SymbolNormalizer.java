package com.cryptoexchange.trading.util;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.ResourceNotFoundException;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Utility class providing deterministic symbol normalization and validation for trading pairs.
 * Enforces canonical uppercase underscore-delimited format (e.g. BTC_USDT) per ADR 0022.
 */
public final class SymbolNormalizer {

    private static final Pattern VALID_SYMBOL_PATTERN =
            Pattern.compile("^[A-Z0-9]{1,10}_[A-Z0-9]{1,10}$");
    private static final int MAX_SYMBOL_LENGTH = 20;

    private SymbolNormalizer() {
        // Utility class: suppress default constructor
    }

    /**
     * Normalizes a raw trading pair symbol into canonical uppercase format with underscore
     * delimiter. Replaces '-' with '_', trims whitespace, converts to uppercase using Locale.ROOT,
     * and verifies syntax constraints.
     *
     * @param rawSymbol user or API input symbol (e.g. "btc_usdt", "BTC-USDT")
     * @return canonical normalized symbol (e.g. "BTC_USDT")
     * @throws ResourceNotFoundException if symbol is null, blank, malformed, or exceeds length
     *     bounds
     */
    public static String normalize(String rawSymbol) {
        if (rawSymbol == null || rawSymbol.isBlank()) {
            String sanitized = (rawSymbol == null) ? "null" : rawSymbol.trim();
            throw new ResourceNotFoundException(
                    ErrorCode.TRADING_PAIR_NOT_FOUND, "Trading pair not found: " + sanitized);
        }

        String trimmed = rawSymbol.trim();
        String replaced = trimmed.replace('-', '_');
        String normalized = replaced.toUpperCase(Locale.ROOT);

        if (normalized.length() > MAX_SYMBOL_LENGTH
                || !VALID_SYMBOL_PATTERN.matcher(normalized).matches()) {
            throw new ResourceNotFoundException(
                    ErrorCode.TRADING_PAIR_NOT_FOUND, "Trading pair not found: " + trimmed);
        }

        return normalized;
    }
}
