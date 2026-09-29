package com.cryptoexchange.common.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.math.BigInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class FixedPointTest {

    @Nested
    @DisplayName("fromBigDecimal conversion")
    class FromBigDecimalTests {

        @Test
        @DisplayName("converts integer BigDecimal to scaled long")
        void convertsIntegerBigDecimal() {
            BigDecimal input = new BigDecimal("1");
            long actual = FixedPoint.fromBigDecimal(input);
            assertThat(actual).isEqualTo(FixedPoint.SCALE);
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
        void rejectsExcessPrecision() {
            BigDecimal input = new BigDecimal("0.000000001"); // 9 decimal places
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
    @DisplayName("multiply operations (zero-GC)")
    class MultiplyTests {

        @Test
        @DisplayName("multiplies price and quantity accurately")
        void multipliesStandardValues() {
            long price = 60_000L * FixedPoint.SCALE; // $60,000.00
            long quantity = 2L * FixedPoint.SCALE; // 2.0 BTC
            long notional = FixedPoint.multiply(price, quantity);
            assertThat(notional).isEqualTo(120_000L * FixedPoint.SCALE); // $120,000.00
        }

        @Test
        @DisplayName("multiplies fractional satoshi values accurately")
        void multipliesFractional() {
            long price = 50_000L * FixedPoint.SCALE; // 50,000.00000000
            long quantity = 50_000_000L; // 0.50000000 BTC
            long notional = FixedPoint.multiply(price, quantity);
            assertThat(notional).isEqualTo(25_000L * FixedPoint.SCALE);
        }

        @Test
        @DisplayName("zero values return 0")
        void zeroValuesReturnZero() {
            assertThat(FixedPoint.multiply(0L, 1000L)).isEqualTo(0L);
            assertThat(FixedPoint.multiply(1000L, 0L)).isEqualTo(0L);
        }

        @Test
        @DisplayName("rejects negative arguments")
        void rejectsNegativeArgs() {
            assertThatThrownBy(() -> FixedPoint.multiply(-1L, 100L))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> FixedPoint.multiply(100L, -1L))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @ParameterizedTest
        @CsvSource({
            "6000000000000, 100000000",
            "12345678901234, 987654321",
            "100000000000000, 5000000000",
            "1, 1",
            "100000000, 100000000",
            "5000000000000000, 100000000"
        })
        @DisplayName("matches BigInteger multiplication baseline")
        void matchesBigIntegerBaseline(long price, long quantity) {
            long actual = FixedPoint.multiply(price, quantity);
            BigInteger expected =
                    BigInteger.valueOf(price)
                            .multiply(BigInteger.valueOf(quantity))
                            .divide(BigInteger.valueOf(FixedPoint.SCALE));
            assertThat(actual).isEqualTo(expected.longValueExact());
        }

        @Test
        @DisplayName("throws ArithmeticException on multiplication overflow")
        void throwsOnOverflow() {
            long huge = Long.MAX_VALUE / 2;
            assertThatThrownBy(() -> FixedPoint.multiply(huge, huge))
                    .isInstanceOf(ArithmeticException.class)
                    .hasMessageContaining("overflow");
        }
    }

    @Nested
    @DisplayName("divide operations (zero-GC)")
    class DivideTests {

        @Test
        @DisplayName("divides quoteAmount by price accurately")
        void dividesStandardValues() {
            long quoteAmount = 120_000L * FixedPoint.SCALE; // $120,000.00
            long price = 60_000L * FixedPoint.SCALE; // $60,000.00
            long quantity = FixedPoint.divide(quoteAmount, price);
            assertThat(quantity).isEqualTo(2L * FixedPoint.SCALE); // 2.0 BTC
        }

        @Test
        @DisplayName("zero quoteAmount returns 0")
        void zeroQuoteReturnsZero() {
            assertThat(FixedPoint.divide(0L, 50_000L * FixedPoint.SCALE)).isEqualTo(0L);
        }

        @Test
        @DisplayName("rejects non-positive price and negative quoteAmount")
        void rejectsInvalidArgs() {
            assertThatThrownBy(() -> FixedPoint.divide(100L, 0L))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> FixedPoint.divide(100L, -5L))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> FixedPoint.divide(-100L, 100L))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @ParameterizedTest
        @CsvSource({
            "12000000000000, 6000000000000",
            "987654321000000, 1234567890",
            "100000000000000, 300000000",
            "100000000, 100000000",
            "5000000000000000, 200000000"
        })
        @DisplayName("matches BigInteger division baseline")
        void matchesBigIntegerBaseline(long quoteAmount, long price) {
            long actual = FixedPoint.divide(quoteAmount, price);
            BigInteger expected =
                    BigInteger.valueOf(quoteAmount)
                            .multiply(BigInteger.valueOf(FixedPoint.SCALE))
                            .divide(BigInteger.valueOf(price));
            assertThat(actual).isEqualTo(expected.longValueExact());
        }

        @Test
        @DisplayName("throws ArithmeticException on division overflow")
        void throwsOnOverflow() {
            long hugeQuote = Long.MAX_VALUE - 100;
            long tinyPrice = 1L;
            assertThatThrownBy(() -> FixedPoint.divide(hugeQuote, tinyPrice))
                    .isInstanceOf(ArithmeticException.class)
                    .hasMessageContaining("overflow");
        }
    }
}
