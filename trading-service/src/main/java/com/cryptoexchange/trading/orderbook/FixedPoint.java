package com.cryptoexchange.trading.orderbook;

import java.math.BigDecimal;

/**
 * Utility for 8-decimal-place fixed-point integer arithmetic (10^8 / Satoshi scale). Ensures exact
 * decimal conversions without IEEE 754 floating-point rounding errors.
 */
public final class FixedPoint {

    public static final long SCALE = 100_000_000L;
    public static final int PRECISION = 8;
    public static final BigDecimal SCALE_BIG_DECIMAL = BigDecimal.valueOf(SCALE);

    private FixedPoint() {
        // Pure utility class
    }

    /**
     * Converts a BigDecimal value to a scaled long (multiplied by 10^8).
     *
     * @param value the BigDecimal value
     * @return the scaled fixed-point long
     * @throws IllegalArgumentException if value is null, negative, or has more than 8 decimal
     *     places
     * @throws ArithmeticException if the scaled value exceeds Long.MAX_VALUE
     */
    public static long fromBigDecimal(BigDecimal value) {
        if (value == null) {
            throw new IllegalArgumentException("value must not be null");
        }
        if (value.signum() < 0) {
            throw new IllegalArgumentException("value must not be negative");
        }
        if (value.stripTrailingZeros().scale() > PRECISION) {
            throw new IllegalArgumentException(
                    "value "
                            + value
                            + " exceeds max supported precision of "
                            + PRECISION
                            + " decimal places");
        }

        BigDecimal scaled = value.multiply(SCALE_BIG_DECIMAL);
        if (scaled.compareTo(BigDecimal.valueOf(Long.MAX_VALUE)) > 0) {
            throw new ArithmeticException("value exceeds maximum representable fixed-point range");
        }
        return scaled.longValueExact();
    }

    /**
     * Converts a scaled long back to a BigDecimal with a scale of 8.
     *
     * @param fixedPointValue the scaled long
     * @return the BigDecimal representation
     * @throws IllegalArgumentException if fixedPointValue is negative
     */
    public static BigDecimal toBigDecimal(long fixedPointValue) {
        if (fixedPointValue < 0) {
            throw new IllegalArgumentException("fixedPointValue must not be negative");
        }
        return BigDecimal.valueOf(fixedPointValue, PRECISION);
    }
}
