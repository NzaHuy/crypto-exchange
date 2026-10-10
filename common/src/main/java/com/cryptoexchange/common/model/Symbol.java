package com.cryptoexchange.common.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import jakarta.validation.constraints.NotNull;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Value object representing a Trading Pair symbol (e.g. BTC_USDT).
 *
 * <p>Enforces standard canonical internal representation (base_quote in uppercase alphanumeric).
 * Provides domain helper methods to extract base asset, quote asset, and UI display format.
 * Serializes as a plain JSON string literal via {@link JsonValue} and deserializes via {@link
 * JsonCreator}.
 *
 * @param value canonical internal trading pair string (e.g. BTC_USDT)
 */
public record Symbol(@NotNull @JsonValue String value) implements Comparable<Symbol> {

    private static final Pattern PATTERN = Pattern.compile("^[A-Z0-9]+_[A-Z0-9]+$");

    /**
     * Compact constructor validating trading pair format.
     *
     * @throws NullPointerException if value is null
     * @throws IllegalArgumentException if value does not match trading pair format or has identical
     *     base/quote
     */
    public Symbol {
        Objects.requireNonNull(value, "Symbol value must not be null");
        if (!PATTERN.matcher(value).matches()) {
            throw new IllegalArgumentException(
                    "Invalid trading pair symbol format '%s'. Must match 'BASE_QUOTE' in uppercase alphanumeric."
                            .formatted(value));
        }
        int delimiterIndex = value.indexOf('_');
        String base = value.substring(0, delimiterIndex);
        String quote = value.substring(delimiterIndex + 1);
        if (base.equals(quote)) {
            throw new IllegalArgumentException(
                    "Base asset and quote asset cannot be identical: '%s'".formatted(value));
        }
    }

    /**
     * Factory method creating a {@link Symbol} from a string value.
     *
     * @param value trading pair string
     * @return constructed Symbol instance, or null if input is null
     */
    @JsonCreator
    public static Symbol of(String value) {
        return value == null ? null : new Symbol(value);
    }

    /**
     * Parses a raw trading pair string by trimming whitespace, converting to uppercase, and
     * normalizing hyphens to underscores.
     *
     * @param raw input trading pair string (e.g. {@code btc-usdt}, {@code BTC_USDT})
     * @return constructed Symbol instance
     * @throws IllegalArgumentException if input is null, blank, or invalid format
     */
    public static Symbol parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Trading pair symbol must not be blank");
        }
        String normalized = raw.trim().toUpperCase().replace('-', '_');
        return new Symbol(normalized);
    }

    /**
     * Safely attempts to parse a raw trading pair string.
     *
     * @param raw input trading pair string
     * @return Optional containing the Symbol if valid, or empty Optional otherwise
     */
    public static Optional<Symbol> tryParse(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(parse(raw));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /**
     * Factory method creating a {@link Symbol} from base and quote assets.
     *
     * @param base base asset
     * @param quote quote asset
     * @return constructed Symbol instance
     */
    public static Symbol of(Asset base, Asset quote) {
        Objects.requireNonNull(base, "Base asset must not be null");
        Objects.requireNonNull(quote, "Quote asset must not be null");
        return new Symbol(base.code() + "_" + quote.code());
    }

    /**
     * Factory method creating a {@link Symbol} from base and quote asset strings.
     *
     * @param base base asset code string
     * @param quote quote asset code string
     * @return constructed Symbol instance
     */
    public static Symbol of(String base, String quote) {
        Objects.requireNonNull(base, "Base asset must not be null");
        Objects.requireNonNull(quote, "Quote asset must not be null");
        return new Symbol(base + "_" + quote);
    }

    /**
     * Resolves the base asset string.
     *
     * @return base asset code string
     */
    public String baseAsset() {
        return value.substring(0, value.indexOf('_'));
    }

    /**
     * Resolves the quote asset string.
     *
     * @return quote asset code string
     */
    public String quoteAsset() {
        return value.substring(value.indexOf('_') + 1);
    }

    /**
     * Resolves the base {@link Asset} value object.
     *
     * @return base asset value object
     */
    public Asset base() {
        return Asset.of(baseAsset());
    }

    /**
     * Resolves the quote {@link Asset} value object.
     *
     * @return quote asset value object
     */
    public Asset quote() {
        return Asset.of(quoteAsset());
    }

    /**
     * Formats the trading pair for UI display with a slash (e.g. BTC/USDT).
     *
     * @return display format string
     */
    public String displayFormat() {
        return value.replace('_', '/');
    }

    @Override
    public int compareTo(Symbol other) {
        return this.value.compareTo(other.value);
    }

    @Override
    public String toString() {
        return value;
    }
}
