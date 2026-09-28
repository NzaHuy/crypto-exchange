package com.cryptoexchange.marketdata.domain.reference;

import com.cryptoexchange.common.model.Symbol;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** Immutable domain representation of an external reference order book depth snapshot. */
public record ReferenceOrderBook(
        Symbol symbol,
        long lastUpdateId,
        List<PriceLevel> bids,
        List<PriceLevel> asks,
        Instant timestamp) {

    public ReferenceOrderBook {
        Objects.requireNonNull(symbol, "symbol must not be null");
        Objects.requireNonNull(bids, "bids must not be null");
        Objects.requireNonNull(asks, "asks must not be null");
        Objects.requireNonNull(timestamp, "timestamp must not be null");
        bids = List.copyOf(bids);
        asks = List.copyOf(asks);
    }
}
