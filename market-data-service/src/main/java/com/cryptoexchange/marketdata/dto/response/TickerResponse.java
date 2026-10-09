package com.cryptoexchange.marketdata.dto.response;

import com.cryptoexchange.marketdata.cache.dto.RedisTickerCacheDto;
import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.util.Objects;

/**
 * REST API response representation for 24-hour rolling ticker statistics.
 *
 * <p>All financial prices and volumes are typed as {@link BigDecimal} and formatted as decimal
 * strings during JSON serialization via {@link JsonFormat} per ADR 0005 to prevent floating-point
 * precision loss. Timestamps are formatted as epoch milliseconds.
 *
 * @param symbol canonical trading pair symbol (e.g. BTC_USDT)
 * @param lastPrice last executed trade price
 * @param priceChange 24h absolute price change
 * @param priceChangePercent 24h price change percentage
 * @param highPrice 24h highest execution price
 * @param lowPrice 24h lowest execution price
 * @param volume 24h total traded base asset volume
 * @param quoteVolume 24h total traded quote asset volume
 * @param bestBid best resting bid price
 * @param bestAsk best resting ask price
 * @param timestamp snapshot epoch milliseconds
 */
public record TickerResponse(
        String symbol,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal lastPrice,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal priceChange,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal priceChangePercent,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal highPrice,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal lowPrice,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal volume,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal quoteVolume,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal bestBid,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal bestAsk,
        long timestamp) {

    public TickerResponse {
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

    /**
     * Factory constructor converting internal Redis ticker cache DTO to external REST wire format.
     *
     * @param cacheDto internal cache representation
     * @return constructed TickerResponse
     */
    public static TickerResponse fromCache(RedisTickerCacheDto cacheDto) {
        Objects.requireNonNull(cacheDto, "cacheDto must not be null");
        return new TickerResponse(
                cacheDto.symbol(),
                new BigDecimal(cacheDto.lastPrice()),
                new BigDecimal(cacheDto.priceChange()),
                new BigDecimal(cacheDto.priceChangePercent()),
                new BigDecimal(cacheDto.highPrice()),
                new BigDecimal(cacheDto.lowPrice()),
                new BigDecimal(cacheDto.volume()),
                new BigDecimal(cacheDto.quoteVolume()),
                new BigDecimal(cacheDto.bestBid()),
                new BigDecimal(cacheDto.bestAsk()),
                cacheDto.timestamp());
    }
}
