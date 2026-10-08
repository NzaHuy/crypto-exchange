package com.cryptoexchange.marketdata.cache.dto;

import com.cryptoexchange.marketdata.domain.reference.ReferenceCandle;
import java.util.Objects;

/** High-performance, precision-safe DTO for serializing forming (live) candles to Redis. */
public record RedisCandleCacheDto(
        String symbol,
        String interval,
        long openTime,
        long closeTime,
        String open,
        String high,
        String low,
        String close,
        String volume,
        boolean isClosed) {

    public RedisCandleCacheDto {
        Objects.requireNonNull(symbol, "symbol must not be null");
        Objects.requireNonNull(interval, "interval must not be null");
        Objects.requireNonNull(open, "open must not be null");
        Objects.requireNonNull(high, "high must not be null");
        Objects.requireNonNull(low, "low must not be null");
        Objects.requireNonNull(close, "close must not be null");
        Objects.requireNonNull(volume, "volume must not be null");
    }

    public static RedisCandleCacheDto fromDomain(ReferenceCandle candle) {
        Objects.requireNonNull(candle, "candle must not be null");
        return new RedisCandleCacheDto(
                candle.symbol().value(),
                candle.interval().getCode(),
                candle.openTime().toEpochMilli(),
                candle.closeTime().toEpochMilli(),
                candle.open().toPlainString(),
                candle.high().toPlainString(),
                candle.low().toPlainString(),
                candle.close().toPlainString(),
                candle.volume().toPlainString(),
                candle.isClosed());
    }
}
