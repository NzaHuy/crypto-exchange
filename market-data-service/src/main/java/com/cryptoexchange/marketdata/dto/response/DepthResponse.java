package com.cryptoexchange.marketdata.dto.response;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * REST API response representation for an L2 Order Book Depth Snapshot.
 *
 * <p>Matches the Binance {@code /api/v3/depth} contract with pre-formatted {@code [price,
 * quantity]} string pairs to preserve decimal precision and avoid floating-point allocation
 * overhead.
 *
 * @param bids resting buy price levels ordered descending by price
 * @param asks resting sell price levels ordered ascending by price
 * @param lastUpdateId monotonically increasing sequence identifier for WebSocket synchronization
 */
public record DepthResponse(List<List<String>> bids, List<List<String>> asks, long lastUpdateId) {

    public DepthResponse {
        Objects.requireNonNull(bids, "bids must not be null");
        Objects.requireNonNull(asks, "asks must not be null");
        bids = copyLevels(bids, "bid");
        asks = copyLevels(asks, "ask");
    }

    @Override
    public List<List<String>> bids() {
        return Collections.unmodifiableList(bids);
    }

    @Override
    public List<List<String>> asks() {
        return Collections.unmodifiableList(asks);
    }

    private static List<List<String>> copyLevels(List<List<String>> levels, String sideName) {
        return levels.stream()
                .map(
                        pair -> {
                            Objects.requireNonNull(pair, sideName + " pair must not be null");
                            if (pair.size() != 2) {
                                throw new IllegalArgumentException(
                                        sideName + " level must have [price, quantity] pair");
                            }
                            return List.copyOf(pair);
                        })
                .toList();
    }
}
