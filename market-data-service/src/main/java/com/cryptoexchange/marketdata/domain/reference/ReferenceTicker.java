package com.cryptoexchange.marketdata.domain.reference;

import com.cryptoexchange.common.model.Symbol;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

/** Immutable domain representation of 24-hour rolling ticker statistics. */
public record ReferenceTicker(
        Symbol symbol,
        BigDecimal lastPrice,
        BigDecimal priceChange,
        BigDecimal priceChangePercent,
        BigDecimal highPrice,
        BigDecimal lowPrice,
        BigDecimal volume,
        BigDecimal quoteVolume,
        BigDecimal bestBid,
        BigDecimal bestAsk,
        Instant timestamp) {

    public ReferenceTicker {
        Objects.requireNonNull(symbol, "symbol must not be null");
        Objects.requireNonNull(lastPrice, "lastPrice must not be null");
        Objects.requireNonNull(priceChange, "priceChange must not be null");
        Objects.requireNonNull(priceChangePercent, "priceChangePercent must not be null");
        Objects.requireNonNull(highPrice, "highPrice must not be null");
        Objects.requireNonNull(lowPrice, "lowPrice must not be null");
        Objects.requireNonNull(volume, "volume must not be null");
        Objects.requireNonNull(quoteVolume, "quoteVolume must not be null");
        Objects.requireNonNull(bestBid, "bestBid must not be null");
        Objects.requireNonNull(bestAsk, "bestAsk must not be null");
        Objects.requireNonNull(timestamp, "timestamp must not be null");
    }
}
