package com.cryptoexchange.common.util;

import java.math.BigDecimal;
import java.math.BigInteger;

/**
 * Utility for 8-decimal-place fixed-point integer arithmetic (10^8 / Satoshi scale).
 *
 * <p>Provides zero-GC integer arithmetic (multiply, divide) and boundary conversions between {@link
 * BigDecimal} and primitive fixed-point {@code long} values.
 */
public final class FixedPoint {

    public static final long SCALE = 100_000_000L;
    public static final int PRECISION = 8;
    public static final BigDecimal SCALE_BIG_DECIMAL = BigDecimal.valueOf(SCALE);

    private static final BigInteger BIG_INT_SCALE = BigInteger.valueOf(SCALE);
    private static final BigInteger BIG_INT_MAX_LONG = BigInteger.valueOf(Long.MAX_VALUE);
    private static final long MASK32 = 0xFFFF_FFFFL;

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

    /**
     * Multiplies two fixed-point numbers (price * quantity) to calculate quote notional. Formula:
     * {@code (price * quantity) / 10^8}
     *
     * <p>Executes using pure primitive long arithmetic without object allocation (Zero-GC).
     *
     * @param price the fixed-point price
     * @param quantity the fixed-point quantity
     * @return the calculated quote notional as fixed-point long
     * @throws IllegalArgumentException if price or quantity is negative
     * @throws ArithmeticException if calculation overflows Long.MAX_VALUE
     */
    public static long multiply(long price, long quantity) {
        if (price < 0 || quantity < 0) {
            throw new IllegalArgumentException("Price and quantity must not be negative");
        }
        if (price == 0 || quantity == 0) {
            return 0L;
        }

        long h = Math.multiplyHigh(price, quantity);
        long l = price * quantity;

        if (h == 0 && l >= 0) {
            return l / SCALE;
        }

        if (h >= SCALE || h < 0) {
            throw new ArithmeticException("Fixed-point multiplication overflow");
        }

        long limb1 = l >>> 32;
        long limb0 = l & MASK32;

        long acc1 = (h << 32) | limb1;
        long q1 = acc1 / SCALE;
        long rem = acc1 % SCALE;

        long acc0 = (rem << 32) | limb0;
        long q0 = acc0 / SCALE;

        long result = (q1 << 32) | q0;
        if (result < 0) {
            throw new ArithmeticException("Fixed-point multiplication overflow");
        }
        return result;
    }

    /**
     * Divides a quote notional by a price to calculate base quantity. Formula: {@code (quoteAmount
     * * 10^8) / price}
     *
     * <p>Executes using pure primitive long arithmetic without object allocation for all standard
     * order amounts (Zero-GC up to ~92.2 billion units).
     *
     * @param quoteAmount the fixed-point quote notional
     * @param price the fixed-point price
     * @return the calculated base quantity as fixed-point long
     * @throws IllegalArgumentException if price is <= 0 or quoteAmount is negative
     * @throws ArithmeticException if result overflows Long.MAX_VALUE
     */
    public static long divide(long quoteAmount, long price) {
        if (price <= 0) {
            throw new IllegalArgumentException("Price must be strictly positive");
        }
        if (quoteAmount < 0) {
            throw new IllegalArgumentException("quoteAmount must not be negative");
        }
        if (quoteAmount == 0) {
            return 0L;
        }

        long h = Math.multiplyHigh(quoteAmount, SCALE);
        long l = quoteAmount * SCALE;

        // Zero-GC fast path for all values where quoteAmount * 10^8 fits in signed positive long
        if (h == 0 && l >= 0) {
            return l / price;
        }

        if (h >= price || h < 0) {
            throw new ArithmeticException("Fixed-point division overflow");
        }

        // Exact fallback for astronomical numbers (> $92 billion) where intermediate product
        // exceeds 63 bits
        BigInteger qa = BigInteger.valueOf(quoteAmount);
        BigInteger p = BigInteger.valueOf(price);
        BigInteger result = qa.multiply(BIG_INT_SCALE).divide(p);

        if (result.compareTo(BIG_INT_MAX_LONG) > 0) {
            throw new ArithmeticException("Fixed-point division overflow");
        }
        return result.longValueExact();
    }
}
