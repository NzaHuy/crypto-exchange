package com.cryptoexchange.trading.orderbook;

import com.cryptoexchange.common.model.Symbol;
import java.util.List;
import java.util.Objects;

/**
 * Immutable snapshot of the order book depth (L2 order book) for a trading pair.
 *
 * @param symbol the trading pair symbol
 * @param bids top buy price levels sorted descending by price
 * @param asks top sell price levels sorted ascending by price
 */
public record OrderBookDepth(Symbol symbol, List<PriceLevelView> bids, List<PriceLevelView> asks) {

    public OrderBookDepth {
        Objects.requireNonNull(symbol, "symbol must not be null");
        bids = bids != null ? List.copyOf(bids) : List.of();
        asks = asks != null ? List.copyOf(asks) : List.of();
    }
}
