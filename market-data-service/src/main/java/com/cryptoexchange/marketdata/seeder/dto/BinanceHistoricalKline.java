package com.cryptoexchange.marketdata.seeder.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

/**
 * Immutable domain representation of a historical candlestick (Kline) fetched from Binance REST
 * API.
 */
public record BinanceHistoricalKline(
        Instant openTime,
        BigDecimal openPrice,
        BigDecimal highPrice,
        BigDecimal lowPrice,
        BigDecimal closePrice,
        BigDecimal volume,
        Instant closeTime,
        BigDecimal quoteVolume,
        long tradeCount) {

    public BinanceHistoricalKline {
        Objects.requireNonNull(openTime, "openTime must not be null");
        Objects.requireNonNull(openPrice, "openPrice must not be null");
        Objects.requireNonNull(highPrice, "highPrice must not be null");
        Objects.requireNonNull(lowPrice, "lowPrice must not be null");
        Objects.requireNonNull(closePrice, "closePrice must not be null");
        Objects.requireNonNull(volume, "volume must not be null");
        Objects.requireNonNull(closeTime, "closeTime must not be null");
        Objects.requireNonNull(quoteVolume, "quoteVolume must not be null");

        if (highPrice.compareTo(lowPrice) < 0) {
            throw new IllegalArgumentException("highPrice cannot be lower than lowPrice");
        }
        if (highPrice.compareTo(openPrice) < 0 || highPrice.compareTo(closePrice) < 0) {
            throw new IllegalArgumentException("highPrice must be >= openPrice and closePrice");
        }
        if (lowPrice.compareTo(openPrice) > 0 || lowPrice.compareTo(closePrice) > 0) {
            throw new IllegalArgumentException("lowPrice must be <= openPrice and closePrice");
        }
        if (volume.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("volume cannot be negative");
        }
        if (quoteVolume.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("quoteVolume cannot be negative");
        }
        if (tradeCount < 0) {
            throw new IllegalArgumentException("tradeCount cannot be negative");
        }
        if (closeTime.isBefore(openTime)) {
            throw new IllegalArgumentException("closeTime cannot be before openTime");
        }
    }
}
