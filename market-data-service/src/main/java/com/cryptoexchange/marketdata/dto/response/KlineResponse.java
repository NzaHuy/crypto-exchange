package com.cryptoexchange.marketdata.dto.response;

import com.cryptoexchange.common.enums.CandleInterval;
import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Immutable Binance-compatible candlestick (OHLCV / Kline) response item.
 *
 * <p>Serializes via {@link JsonValue} as a 12-element heterogeneous JSON array {@code [openTime,
 * open, high, low, close, volume, closeTime, quoteVolume, tradeCount, "0", "0", "0"]} per ADR 0027.
 * Numeric prices and volumes are emitted as plain decimal strings to prevent floating-point
 * precision loss and scientific notation in JSON consumers.
 *
 * @param openTime candle bucket start timestamp in epoch milliseconds
 * @param open opening trade price
 * @param high highest trade price within the bucket
 * @param low lowest trade price within the bucket
 * @param close closing trade price
 * @param volume total base asset volume traded
 * @param closeTime candle bucket close timestamp in epoch milliseconds ({@code openTime + interval
 *     - 1ms})
 * @param quoteVolume total quote asset volume traded
 * @param tradeCount number of executed trades in the bucket
 */
@Schema(
        type = "array",
        description =
                "Binance-compatible 12-element heterogeneous OHLCV candlestick array: [openTime,"
                        + " open, high, low, close, volume, closeTime, quoteVolume, tradeCount,"
                        + " \"0\", \"0\", \"0\"]. Prices and volumes are decimal strings.",
        example =
                "[1735689600000, \"65000.00\", \"65250.00\", \"64900.00\", \"65100.50\","
                        + " \"12.34500000\", 1735689659999, \"803665.67\", 42, \"0\", \"0\","
                        + " \"0\"]")
public record KlineResponse(
        long openTime,
        BigDecimal open,
        BigDecimal high,
        BigDecimal low,
        BigDecimal close,
        BigDecimal volume,
        long closeTime,
        BigDecimal quoteVolume,
        long tradeCount) {

    public KlineResponse {
        Objects.requireNonNull(open, "open must not be null");
        Objects.requireNonNull(high, "high must not be null");
        Objects.requireNonNull(low, "low must not be null");
        Objects.requireNonNull(close, "close must not be null");
        Objects.requireNonNull(volume, "volume must not be null");
        Objects.requireNonNull(quoteVolume, "quoteVolume must not be null");
        if (closeTime < openTime) {
            throw new IllegalArgumentException("closeTime must not be before openTime");
        }
        if (tradeCount < 0) {
            throw new IllegalArgumentException("tradeCount must not be negative");
        }
    }

    /**
     * Constructs a {@link KlineResponse} from a continuous aggregate bucket timestamp and interval,
     * computing {@code closeTime} as {@code openTime + intervalDuration - 1ms}.
     *
     * @param interval candlestick timeframe interval
     * @param bucket bucket start instant
     * @param open opening price
     * @param high highest price
     * @param low lowest price
     * @param close closing price
     * @param volume base asset volume
     * @param quoteVolume quote asset volume
     * @param tradeCount number of trades
     * @return constructed KlineResponse
     */
    public static KlineResponse of(
            CandleInterval interval,
            Instant bucket,
            BigDecimal open,
            BigDecimal high,
            BigDecimal low,
            BigDecimal close,
            BigDecimal volume,
            BigDecimal quoteVolume,
            long tradeCount) {
        Objects.requireNonNull(interval, "interval must not be null");
        Objects.requireNonNull(bucket, "bucket must not be null");
        long openTimeMs = bucket.toEpochMilli();
        long closeTimeMs = openTimeMs + interval.getDuration().toMillis() - 1L;
        return new KlineResponse(
                openTimeMs, open, high, low, close, volume, closeTimeMs, quoteVolume, tradeCount);
    }

    /**
     * Serializes this candlestick into the 12-element Binance kline array format.
     *
     * @return unmodifiable 12-element array payload
     */
    @JsonValue
    public List<Object> toBinanceArray() {
        return List.of(
                openTime,
                open.toPlainString(),
                high.toPlainString(),
                low.toPlainString(),
                close.toPlainString(),
                volume.toPlainString(),
                closeTime,
                quoteVolume.toPlainString(),
                tradeCount,
                "0",
                "0",
                "0");
    }
}
