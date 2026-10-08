package com.cryptoexchange.marketdata.cache.dto;

import com.cryptoexchange.marketdata.domain.reference.ReferenceTicker;
import java.util.Objects;

/**
 * High-performance, precision-safe DTO for serializing 24h ticker snapshots to Redis.
 *
 * <p>All prices and volumes are formatted as plain strings to prevent floating-point loss in client
 * runtimes, and timestamps are stored as epoch milliseconds.
 */
public record RedisTickerCacheDto(
        String symbol,
        String lastPrice,
        String priceChange,
        String priceChangePercent,
        String highPrice,
        String lowPrice,
        String volume,
        String quoteVolume,
        String bestBid,
        String bestAsk,
        long timestamp) {

    public RedisTickerCacheDto {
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
    }

    public static RedisTickerCacheDto fromDomain(ReferenceTicker ticker) {
        Objects.requireNonNull(ticker, "ticker must not be null");
        return new RedisTickerCacheDto(
                ticker.symbol().value(),
                ticker.lastPrice().toPlainString(),
                ticker.priceChange().toPlainString(),
                ticker.priceChangePercent().toPlainString(),
                ticker.highPrice().toPlainString(),
                ticker.lowPrice().toPlainString(),
                ticker.volume().toPlainString(),
                ticker.quoteVolume().toPlainString(),
                ticker.bestBid().toPlainString(),
                ticker.bestAsk().toPlainString(),
                ticker.timestamp().toEpochMilli());
    }
}
