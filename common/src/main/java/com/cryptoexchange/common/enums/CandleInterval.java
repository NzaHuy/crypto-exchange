package com.cryptoexchange.common.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * Standardized candlestick timeframe intervals supported across REST, Kafka, and WebSocket streams.
 */
public enum CandleInterval {
    ONE_MINUTE("1m"),
    FIVE_MINUTES("5m"),
    FIFTEEN_MINUTES("15m"),
    ONE_HOUR("1h"),
    FOUR_HOURS("4h"),
    ONE_DAY("1d");

    private final String code;

    CandleInterval(String code) {
        this.code = code;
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
