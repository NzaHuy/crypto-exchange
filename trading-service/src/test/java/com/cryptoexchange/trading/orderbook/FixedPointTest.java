package com.cryptoexchange.trading.orderbook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class FixedPointTest {

    @Nested
    @DisplayName("fromBigDecimal conversion")
    class FromBigDecimalTests {

        @Test
        @DisplayName("converts integer BigDecimal to scaled long")
        void convertsIntegerBigDecimal() {
            BigDecimal input = new BigDecimal("1");
            long actual = FixedPoint.fromBigDecimal(input);
            assertThat(actual).isEqualTo(100_000_000L);
        }

        @Test
        @DisplayName("converts fractional BigDecimal with 8 decimal places")
        void convertsEightDecimals() {
            BigDecimal input = new BigDecimal("0.00000001");
            long actual = FixedPoint.fromBigDecimal(input);
            assertThat(actual).isEqualTo(1L);
        }

        @Test
        @DisplayName("converts typical Bitcoin price accurately")
        void convertsBitcoinPrice() {
            BigDecimal input = new BigDecimal("65432.12345678");
            long actual = FixedPoint.fromBigDecimal(input);
            assertThat(actual).isEqualTo(6_543_212_345_678L);
        }

        @Test
        @DisplayName("rejects null BigDecimal input")
        void rejectsNull() {
            assertThatThrownBy(() -> FixedPoint.fromBigDecimal(null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("must not be null");
        }

        @Test
        @DisplayName("rejects BigDecimal with more than 8 decimal places")
        void rejectsExcessiveScale() {
            BigDecimal input = new BigDecimal("0.123456789");
            assertThatThrownBy(() -> FixedPoint.fromBigDecimal(input))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("exceeds max supported precision of 8 decimal places");
        }

        @Test
        @DisplayName("rejects negative BigDecimal values")
        void rejectsNegativeValues() {
            BigDecimal input = new BigDecimal("-10.5");
            assertThatThrownBy(() -> FixedPoint.fromBigDecimal(input))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("must not be negative");
        }
    }

    @Nested
    @DisplayName("toBigDecimal conversion")
    class ToBigDecimalTests {

        @Test
        @DisplayName("converts scaled long to BigDecimal with scale 8")
        void convertsScaledLong() {
            long input = 6_543_212_345_678L;
            BigDecimal actual = FixedPoint.toBigDecimal(input);
            assertThat(actual).isEqualByComparingTo(new BigDecimal("65432.12345678"));
            assertThat(actual.scale()).isEqualTo(8);
        }

        @Test
        @DisplayName("converts single satoshi unit")
        void convertsSingleSatoshi() {
            long input = 1L;
            BigDecimal actual = FixedPoint.toBigDecimal(input);
            assertThat(actual).isEqualByComparingTo(new BigDecimal("0.00000001"));
            assertThat(actual.scale()).isEqualTo(8);
        }

        @Test
        @DisplayName("rejects negative fixed point values")
        void rejectsNegativeValues() {
            assertThatThrownBy(() -> FixedPoint.toBigDecimal(-1L))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("must not be negative");
        }
    }

    @Nested
    @DisplayName("multiply (notional calculation)")
    class MultiplyTests {

        @Test
        @DisplayName("multiplies price and quantity to calculate quote notional")
        void calculatesQuoteNotional() {
            // Price: 60,000.00 USDT -> 6,000,000,000,000L
            // Quantity: 2.5 BTC -> 250,000,000L
            // Expected Notional: 150,000.00 USDT -> 15,000,000,000,000L
            long price = 6_000_000_000_000L;
            long quantity = 250_000_000L;
            long notional = FixedPoint.multiply(price, quantity);
            assertThat(notional).isEqualTo(15_000_000_000_000L);
        }

        @Test
        @DisplayName("calculates notional without overflow for large trading amounts")
        void calculatesLargeAmountWithoutOverflow() {
            // Price: 1,000,000.00 -> 100,000,000,000,000L
            // Quantity: 50,000.00 -> 5,000,000,000,000L
            // Product before dividing by 10^8 would overflow standard signed long (5 x 10^26 > 9 x
            // 10^18)
            long price = 100_000_000_000_000L;
            long quantity = 5_000_000_000_000L;
            long notional = FixedPoint.multiply(price, quantity);
            // Expected: 50,000,000,000.00 -> 5,000,000,000,000,000,000L
            assertThat(notional).isEqualTo(5_000_000_000_000_000_000L);
        }

        @Test
        @DisplayName("throws ArithmeticException if result exceeds Long.MAX_VALUE")
        void throwsOnResultOverflow() {
            long hugePrice = Long.MAX_VALUE;
            long hugeQuantity = Long.MAX_VALUE;
            assertThatThrownBy(() -> FixedPoint.multiply(hugePrice, hugeQuantity))
                    .isInstanceOf(ArithmeticException.class)
                    .hasMessageContaining("overflow");
        }
    }

    @Nested
    @DisplayName("divide (base quantity calculation)")
    class DivideTests {

        @Test
        @DisplayName("divides quote notional by price to get base quantity")
        void calculatesBaseQuantity() {
            // Notional: 150,000.00 USDT -> 15,000,000,000,000L
            // Price: 60,000.00 USDT -> 6,000,000,000,000L
            // Expected Quantity: 2.5 BTC -> 250,000,000L
            long notional = 15_000_000_000_000L;
            long price = 6_000_000_000_000L;
            long quantity = FixedPoint.divide(notional, price);
            assertThat(quantity).isEqualTo(250_000_000L);
        }

        @Test
        @DisplayName("throws IllegalArgumentException when dividing by zero or negative price")
        void rejectsZeroOrNegativeDivisor() {
            assertThatThrownBy(() -> FixedPoint.divide(1_000_000L, 0L))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Price must be strictly positive");

            assertThatThrownBy(() -> FixedPoint.divide(1_000_000L, -100L))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Price must be strictly positive");
        }
    }
}
