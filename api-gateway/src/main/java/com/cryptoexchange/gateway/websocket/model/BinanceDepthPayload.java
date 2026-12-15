package com.cryptoexchange.gateway.websocket.model;

import java.util.Collections;
import java.util.List;

/** Public partial order book snapshot for {@code <symbol>@depth20}. */
public record BinanceDepthPayload(
        long lastUpdateId, List<List<String>> bids, List<List<String>> asks) {

    public BinanceDepthPayload {
        bids = bids.stream().map(List::copyOf).toList();
        asks = asks.stream().map(List::copyOf).toList();
    }

    @Override
    public List<List<String>> bids() {
        return Collections.unmodifiableList(bids);
    }

    @Override
    public List<List<String>> asks() {
        return Collections.unmodifiableList(asks);
    }
}
