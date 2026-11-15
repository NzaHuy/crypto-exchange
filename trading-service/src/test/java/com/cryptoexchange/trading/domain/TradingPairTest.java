package com.cryptoexchange.trading.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TradingPairTest {

    @Test
    @DisplayName("TradingPair entity enforces equals and hashCode contracts")
    void shouldAdhereToEqualsAndHashCodeContract() {
        UUID id1 = UUID.fromString("01930000-0000-7000-8000-000000000001");
        UUID id2 = UUID.fromString("01930000-0000-7000-8000-000000000002");
        Instant now = Instant.now();

        TradingPair pair1 =
                new TradingPair(
                        id1,
                        "BTC_USDT",
                        "BTC",
                        "USDT",
                        TradingPairStatus.TRADING,
                        2,
                        5,
                        new BigDecimal("0.01000000"),
                        new BigDecimal("0.00001000"),
                        new BigDecimal("0.00001000"),
                        new BigDecimal("100.00000000"),
                        new BigDecimal("1000.00000000"),
                        new BigDecimal("1000000.00000000"),
                        new BigDecimal("5.00000000"),
                        new BigDecimal("0.001000"),
                        new BigDecimal("0.001000"),
                        now,
                        now);

        TradingPair pair1Copy =
                new TradingPair(
                        id1,
                        "BTC_USDT",
                        "BTC",
                        "USDT",
                        TradingPairStatus.TRADING,
                        2,
                        5,
                        new BigDecimal("0.01000000"),
                        new BigDecimal("0.00001000"),
                        new BigDecimal("0.00001000"),
                        new BigDecimal("100.00000000"),
                        new BigDecimal("1000.00000000"),
                        new BigDecimal("1000000.00000000"),
                        new BigDecimal("5.00000000"),
                        new BigDecimal("0.001000"),
                        new BigDecimal("0.001000"),
                        now,
                        now);

        TradingPair pair2 =
                new TradingPair(
                        id2,
                        "ETH_USDT",
                        "ETH",
                        "USDT",
                        TradingPairStatus.TRADING,
                        2,
                        4,
                        new BigDecimal("0.01000000"),
                        new BigDecimal("0.00010000"),
                        new BigDecimal("0.00010000"),
                        new BigDecimal("1000.00000000"),
                        new BigDecimal("100.00000000"),
                        new BigDecimal("100000.00000000"),
                        new BigDecimal("5.00000000"),
                        new BigDecimal("0.001000"),
                        new BigDecimal("0.001000"),
                        now,
                        now);

        // Reflexive
        assertThat(pair1).isEqualTo(pair1);
        // Symmetric
        assertThat(pair1).isEqualTo(pair1Copy);
        assertThat(pair1Copy).isEqualTo(pair1);
        // Non-equal
        assertThat(pair1).isNotEqualTo(pair2);
        assertThat(pair1).isNotEqualTo(null);
        assertThat(pair1).isNotEqualTo("some string");

        // HashCode consistent
        assertThat(pair1.hashCode()).isEqualTo(pair1Copy.hashCode());
    }

    @Test
    @DisplayName("TradingPair getters return expected properties")
    void shouldReturnConfiguredProperties() {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        TradingPair pair =
                new TradingPair(
                        id,
                        "SOL_USDT",
                        "SOL",
                        "USDT",
                        TradingPairStatus.HALTED,
                        2,
                        3,
                        new BigDecimal("0.01000000"),
                        new BigDecimal("0.00100000"),
                        new BigDecimal("0.00100000"),
                        new BigDecimal("10000.00000000"),
                        new BigDecimal("1.00000000"),
                        new BigDecimal("10000.00000000"),
                        new BigDecimal("5.00000000"),
                        new BigDecimal("0.001000"),
                        new BigDecimal("0.001000"),
                        now,
                        now);

        assertThat(pair.getId()).isEqualTo(id);
        assertThat(pair.getSymbol()).isEqualTo("SOL_USDT");
        assertThat(pair.getDisplaySymbol()).isEqualTo("SOL/USDT");
        assertThat(pair.getBaseAsset()).isEqualTo("SOL");
        assertThat(pair.getQuoteAsset()).isEqualTo("USDT");
        assertThat(pair.getStatus()).isEqualTo(TradingPairStatus.HALTED);
        assertThat(pair.getPricePrecision()).isEqualTo(2);
        assertThat(pair.getQuantityPrecision()).isEqualTo(3);
        assertThat(pair.getTickSize()).isEqualByComparingTo("0.01000000");
        assertThat(pair.getStepSize()).isEqualByComparingTo("0.00100000");
        assertThat(pair.getMinQuantity()).isEqualByComparingTo("0.00100000");
        assertThat(pair.getMaxQuantity()).isEqualByComparingTo("10000.00000000");
        assertThat(pair.getMinPrice()).isEqualByComparingTo("1.00000000");
        assertThat(pair.getMaxPrice()).isEqualByComparingTo("10000.00000000");
        assertThat(pair.getMinNotional()).isEqualByComparingTo("5.00000000");
        assertThat(pair.getMakerFeeRate()).isEqualByComparingTo("0.001000");
        assertThat(pair.getTakerFeeRate()).isEqualByComparingTo("0.001000");
        assertThat(pair.getCreatedAt()).isEqualTo(now);
        assertThat(pair.getUpdatedAt()).isEqualTo(now);
    }
}
