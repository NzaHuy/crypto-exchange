package com.cryptoexchange.marketdata.dto.response;

import com.cryptoexchange.marketdata.cache.dto.RedisTickerCacheDto;
import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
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
@Schema(description = "24-hour rolling market ticker statistics for a trading pair.")
public record TickerResponse(
        @Schema(description = "Canonical trading pair symbol", example = "BTC_USDT") String symbol,
        @Schema(description = "Last executed trade price", example = "65000.50")
                @JsonFormat(shape = JsonFormat.Shape.STRING)
                BigDecimal lastPrice,
        @Schema(description = "24-hour absolute price change", example = "1500.00")
                @JsonFormat(shape = JsonFormat.Shape.STRING)
                BigDecimal priceChange,
        @Schema(description = "24-hour percentage price change", example = "2.36")
                @JsonFormat(shape = JsonFormat.Shape.STRING)
                BigDecimal priceChangePercent,
        @Schema(description = "24-hour highest trade price", example = "66000.00")
                @JsonFormat(shape = JsonFormat.Shape.STRING)
                BigDecimal highPrice,
        @Schema(description = "24-hour lowest trade price", example = "63200.00")
                @JsonFormat(shape = JsonFormat.Shape.STRING)
                BigDecimal lowPrice,
        @Schema(description = "24-hour total traded base asset volume", example = "12345.67890000")
                @JsonFormat(shape = JsonFormat.Shape.STRING)
                BigDecimal volume,
        @Schema(description = "24-hour total traded quote asset volume", example = "802469135.80")
                @JsonFormat(shape = JsonFormat.Shape.STRING)
                BigDecimal quoteVolume,
        @Schema(description = "Best resting bid price", example = "65000.00")
                @JsonFormat(shape = JsonFormat.Shape.STRING)
                BigDecimal bestBid,
        @Schema(description = "Best resting ask price", example = "65000.50")
                @JsonFormat(shape = JsonFormat.Shape.STRING)
                BigDecimal bestAsk,
        @Schema(
                        description = "Snapshot timestamp in UTC epoch milliseconds",
                        example = "1735689600000")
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
