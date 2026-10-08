package com.cryptoexchange.marketdata.cache.dto;

import com.cryptoexchange.marketdata.domain.reference.PriceLevel;
import com.cryptoexchange.marketdata.domain.reference.ReferenceOrderBook;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * High-performance, pre-formatted DTO for serializing L2 order book depth snapshots to Redis.
 *
 * <p>Bids and asks are formatted directly as arrays of [price, quantity] string pairs to match
 * exchange wire conventions and allow zero-overhead passthrough to REST and WebSocket consumers.
 */
public record RedisOrderBookCacheDto(
        String symbol,
        long lastUpdateId,
        List<List<String>> bids,
        List<List<String>> asks,
        long timestamp) {

    public RedisOrderBookCacheDto {
        Objects.requireNonNull(symbol, "symbol must not be null");
        Objects.requireNonNull(bids, "bids must not be null");
        Objects.requireNonNull(asks, "asks must not be null");
        bids = List.copyOf(bids);
        asks = List.copyOf(asks);
    }

    @Override
    public List<List<String>> bids() {
        return java.util.Collections.unmodifiableList(bids);
    }

    @Override
    public List<List<String>> asks() {
        return java.util.Collections.unmodifiableList(asks);
    }

    public static RedisOrderBookCacheDto fromDomain(ReferenceOrderBook orderBook) {
        Objects.requireNonNull(orderBook, "orderBook must not be null");
        return new RedisOrderBookCacheDto(
                orderBook.symbol().value(),
                orderBook.lastUpdateId(),
                toPairList(orderBook.bids()),
                toPairList(orderBook.asks()),
                orderBook.timestamp().toEpochMilli());
    }

    private static List<List<String>> toPairList(List<PriceLevel> levels) {
        if (levels == null || levels.isEmpty()) {
            return List.of();
        }
        List<List<String>> list = new ArrayList<>(levels.size());
        for (PriceLevel level : levels) {
            list.add(List.of(level.price().toPlainString(), level.quantity().toPlainString()));
        }
        return list;
    }
}
