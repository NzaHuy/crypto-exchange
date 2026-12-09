package com.cryptoexchange.common.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.time.Duration;

/**
 * Standardized candlestick timeframe intervals supported across REST, Kafka, and WebSocket streams.
 */
public enum CandleInterval {
    ONE_MINUTE("1m", Duration.ofMinutes(1)),
    FIVE_MINUTES("5m", Duration.ofMinutes(5)),
    FIFTEEN_MINUTES("15m", Duration.ofMinutes(15)),
    ONE_HOUR("1h", Duration.ofHours(1)),
    FOUR_HOURS("4h", Duration.ofHours(4)),
    ONE_DAY("1d", Duration.ofDays(1));

    private final String code;
    private final Duration duration;

    CandleInterval(String code, Duration duration) {
        this.code = code;
        this.duration = duration;
    }

    /**
     * Returns the string code representation (e.g. "1m", "1h").
     *
     * @return interval code
     */
    @JsonValue
    public String getCode() {
        return code;
    }

    /**
     * Returns the duration represented by this candlestick interval.
     *
     * @return interval duration
     */
    public Duration getDuration() {
        return duration;
    }

    /**
     * Parses an interval string code into its corresponding enum constant.
     *
     * @param code string code (e.g. "1m")
     * @return matching CandleInterval
     * @throws IllegalArgumentException if code is unrecognized or null
     */
    @JsonCreator
    public static CandleInterval fromCode(String code) {
        if (code == null) {
            throw new IllegalArgumentException("Interval code must not be null");
        }
        for (CandleInterval interval : values()) {
            if (interval.code.equalsIgnoreCase(code.trim())) {
                return interval;
            }
        }
        throw new IllegalArgumentException("Unknown candle interval: " + code);
    }
}
