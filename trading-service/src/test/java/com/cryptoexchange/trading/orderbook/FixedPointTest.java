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
}
