package com.cryptoexchange.trading.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LiquidityBotPropertiesTest {

    @Test
    void appliesDefaultsWhenOptionalFieldsAreOmitted() {
        LiquidityBotProperties props =
                new LiquidityBotProperties(false, null, 0, null, null, null, 0L, null);

        assertThat(props.enabled()).isFalse();
        assertThat(props.botUserId()).isEqualTo(LiquidityBotProperties.DEFAULT_BOT_USER_ID);
        assertThat(props.layers()).isEqualTo(LiquidityBotProperties.DEFAULT_LAYERS);
        assertThat(props.spreadPercent())
                .isEqualByComparingTo(LiquidityBotProperties.DEFAULT_SPREAD_PERCENT);
        assertThat(props.orderSize())
                .isEqualByComparingTo(LiquidityBotProperties.DEFAULT_ORDER_SIZE);
        assertThat(props.symbolOrderSizes()).isEmpty();
        assertThat(props.refreshIntervalMs())
                .isEqualTo(LiquidityBotProperties.DEFAULT_REFRESH_INTERVAL_MS);
        assertThat(props.symbols()).isEmpty();
    }

    @Test
    void resolvesSymbolOrderSizeOverrideOrFallsBackToDefault() {
        LiquidityBotProperties props =
                new LiquidityBotProperties(
                        true,
                        UUID.randomUUID(),
                        3,
                        new BigDecimal("0.5"),
                        new BigDecimal("0.01"),
                        Map.of("SOL_USDT", new BigDecimal("0.25")),
                        5000L,
                        List.of("BTC_USDT", "SOL_USDT"));

        assertThat(props.resolveOrderSize("SOL_USDT")).isEqualByComparingTo("0.25");
        assertThat(props.resolveOrderSize("BTC_USDT")).isEqualByComparingTo("0.01");
    }

    @Test
    void rejectsNonPositiveConfigurationValues() {
        assertThatThrownBy(
                        () ->
                                new LiquidityBotProperties(
                                        true, null, -1, null, null, null, 1000L, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(
                        () ->
                                new LiquidityBotProperties(
                                        true, null, 3, BigDecimal.ZERO, null, null, 1000L, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(
                        () ->
                                new LiquidityBotProperties(
                                        true, null, 3, null, BigDecimal.ZERO, null, 1000L, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(
                        () ->
                                new LiquidityBotProperties(
                                        true,
                                        null,
                                        3,
                                        null,
                                        null,
                                        Map.of("BTC_USDT", BigDecimal.ZERO),
                                        1000L,
                                        null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(
                        () ->
                                new LiquidityBotProperties(
                                        true, null, 3, null, null, null, -10L, null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
