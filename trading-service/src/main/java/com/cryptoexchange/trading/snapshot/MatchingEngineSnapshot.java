package com.cryptoexchange.trading.snapshot;

import com.cryptoexchange.common.model.Symbol;
import java.util.List;
import java.util.Objects;

/** Immutable DTO representing the point-in-time state of a matching engine for a trading pair. */
public record MatchingEngineSnapshot(
        int version,
        Symbol symbol,
        long snapshotTimestamp,
        int kafkaPartition,
        long lastKafkaOffset,
        long tradeSequence,
        long orderSequence,
        long lastTradedPrice,
        List<RestingOrderDto> bids,
        List<RestingOrderDto> asks,
        List<RestingOrderDto> stopBids,
        List<RestingOrderDto> stopAsks,
        long checksum) {

    public static final int CURRENT_VERSION = 1;

    public MatchingEngineSnapshot {
        Objects.requireNonNull(symbol, "symbol must not be null");
        bids = (bids != null) ? List.copyOf(bids) : List.of();
        asks = (asks != null) ? List.copyOf(asks) : List.of();
        stopBids = (stopBids != null) ? List.copyOf(stopBids) : List.of();
        stopAsks = (stopAsks != null) ? List.copyOf(stopAsks) : List.of();
    }

    public MatchingEngineSnapshot(
            int version,
            Symbol symbol,
            long snapshotTimestamp,
            long lastKafkaOffset,
            long tradeSequence,
            long orderSequence,
            long lastTradedPrice,
            List<RestingOrderDto> bids,
            List<RestingOrderDto> asks,
            List<RestingOrderDto> stopBids,
            List<RestingOrderDto> stopAsks,
            long checksum) {
        this(
                version,
                symbol,
                snapshotTimestamp,
                0,
                lastKafkaOffset,
                tradeSequence,
                orderSequence,
                lastTradedPrice,
                bids,
                asks,
                stopBids,
                stopAsks,
                checksum);
    }

    public MatchingEngineSnapshot withChecksum(long newChecksum) {
        return new MatchingEngineSnapshot(
                version,
                symbol,
                snapshotTimestamp,
                kafkaPartition,
                lastKafkaOffset,
                tradeSequence,
                orderSequence,
                lastTradedPrice,
                bids,
                asks,
                stopBids,
                stopAsks,
                newChecksum);
    }
}
