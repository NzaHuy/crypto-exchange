package com.cryptoexchange.marketdata.dto.response;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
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
@Schema(
        description =
                "Level-2 order book depth snapshot containing resting bids and asks as"
                        + " [price, quantity] decimal string pairs.")
public record DepthResponse(
        List<List<String>> bids,
        List<List<String>> asks,
        @Schema(
                        description =
                                "Monotonically increasing sequence identifier for stream"
                                        + " synchronization",
                        example = "1029384756")
                long lastUpdateId) {

    public DepthResponse {
        Objects.requireNonNull(bids, "bids must not be null");
        Objects.requireNonNull(asks, "asks must not be null");
        bids = copyLevels(bids, "bid");
        asks = copyLevels(asks, "ask");
    }

    @Override
    @ArraySchema(
            arraySchema =
                    @Schema(
                            description =
                                    "Resting buy price levels ordered descending by price as"
                                            + " [price, quantity] decimal string pairs",
                            example =
                                    "[[\"65000.00\", \"1.25000000\"], [\"64999.50\","
                                            + " \"0.50000000\"]]"))
    public List<List<String>> bids() {
        return Collections.unmodifiableList(bids);
    }

    @Override
    @ArraySchema(
            arraySchema =
                    @Schema(
                            description =
                                    "Resting sell price levels ordered ascending by price as"
                                            + " [price, quantity] decimal string pairs",
                            example =
                                    "[[\"65000.50\", \"0.75000000\"], [\"65001.00\","
                                            + " \"2.10000000\"]]"))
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
