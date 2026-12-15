package com.cryptoexchange.marketdata.domain.reference;

import com.cryptoexchange.common.model.Symbol;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * External reference order book snapshot. The source depth limit can exceed the number of levels
 * currently present on either side. A zero limit means the source did not specify one.
 */
public record ReferenceOrderBook(
        Symbol symbol,
        long lastUpdateId,
        List<PriceLevel> bids,
        List<PriceLevel> asks,
        Instant timestamp,
        int depthLimit) {

    public ReferenceOrderBook(
            Symbol symbol,
            long lastUpdateId,
            List<PriceLevel> bids,
            List<PriceLevel> asks,
            Instant timestamp) {
        this(symbol, lastUpdateId, bids, asks, timestamp, 0);
    }

    public ReferenceOrderBook {
        Objects.requireNonNull(symbol, "symbol must not be null");
        Objects.requireNonNull(bids, "bids must not be null");
        Objects.requireNonNull(asks, "asks must not be null");
        Objects.requireNonNull(timestamp, "timestamp must not be null");
        bids = List.copyOf(bids);
        asks = List.copyOf(asks);
    }
}
