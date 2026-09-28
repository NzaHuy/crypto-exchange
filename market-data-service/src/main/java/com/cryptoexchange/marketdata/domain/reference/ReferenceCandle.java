package com.cryptoexchange.marketdata.domain.reference;

import com.cryptoexchange.common.enums.CandleInterval;
import com.cryptoexchange.common.model.Symbol;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

/** Immutable domain representation of a reference candlestick bar. */
public record ReferenceCandle(
        Symbol symbol,
        CandleInterval interval,
        Instant openTime,
        Instant closeTime,
        BigDecimal open,
        BigDecimal high,
        BigDecimal low,
        BigDecimal close,
        BigDecimal volume,
        boolean isClosed) {

    public ReferenceCandle {
        Objects.requireNonNull(symbol, "symbol must not be null");
        Objects.requireNonNull(interval, "interval must not be null");
        Objects.requireNonNull(openTime, "openTime must not be null");
        Objects.requireNonNull(closeTime, "closeTime must not be null");
        Objects.requireNonNull(open, "open must not be null");
        Objects.requireNonNull(high, "high must not be null");
        Objects.requireNonNull(low, "low must not be null");
        Objects.requireNonNull(close, "close must not be null");
        Objects.requireNonNull(volume, "volume must not be null");
    }
}
