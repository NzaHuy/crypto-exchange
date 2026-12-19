package com.cryptoexchange.trading.config;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuration properties for the scheduled liquidity seeder bot.
 *
 * @param enabled operational kill-switch (default {@code false})
 * @param botUserId synthetic user UUID owning the bot's orders
 * @param layers number of bid and ask price layers to maintain per symbol (default {@code 5})
 * @param spreadPercent percentage step between adjacent layers relative to mid-price (default
 *     {@code 0.2} = 0.2%)
 * @param orderSize default base-asset quantity per order (default {@code 0.01})
 * @param symbolOrderSizes optional per-symbol base-asset quantity overrides keyed by canonical
 *     symbol (e.g. {@code SOL_USDT: 0.1})
 * @param refreshIntervalMs delay in milliseconds between refresh cycles (default {@code 30000})
 * @param symbols optional list of symbols to seed; when empty, all {@code TRADING} pairs are seeded
 */
@ConfigurationProperties(prefix = "trading.liquidity-bot")
public record LiquidityBotProperties(
        @DefaultValue("false") boolean enabled,
        UUID botUserId,
        Integer layers,
        BigDecimal spreadPercent,
        BigDecimal orderSize,
        Map<String, BigDecimal> symbolOrderSizes,
        Long refreshIntervalMs,
        List<String> symbols) {

    public static final UUID DEFAULT_BOT_USER_ID =
            UUID.fromString("01930000-0000-7000-8000-000000000099");
    public static final int DEFAULT_LAYERS = 5;
    public static final BigDecimal DEFAULT_SPREAD_PERCENT = new BigDecimal("0.2");
    public static final BigDecimal DEFAULT_ORDER_SIZE = new BigDecimal("0.01");
    public static final long DEFAULT_REFRESH_INTERVAL_MS = 30_000L;

    public LiquidityBotProperties {
        if (botUserId == null) {
            botUserId = DEFAULT_BOT_USER_ID;
        }
        if (layers == null) {
            layers = DEFAULT_LAYERS;
        }
        if (layers < 1) {
            throw new IllegalArgumentException("trading.liquidity-bot.layers must be at least 1");
        }
        if (spreadPercent == null) {
            spreadPercent = DEFAULT_SPREAD_PERCENT;
        }
        if (spreadPercent.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException(
                    "trading.liquidity-bot.spread-percent must be positive");
        }
        if (orderSize == null) {
            orderSize = DEFAULT_ORDER_SIZE;
        }
        if (orderSize.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("trading.liquidity-bot.order-size must be positive");
        }
        if (symbolOrderSizes == null) {
            symbolOrderSizes = Map.of();
        } else {
            symbolOrderSizes.forEach(
                    (sym, qty) -> {
                        if (qty == null || qty.compareTo(BigDecimal.ZERO) <= 0) {
                            throw new IllegalArgumentException(
                                    "trading.liquidity-bot.symbol-order-sizes["
                                            + sym
                                            + "] must be positive");
                        }
                    });
            symbolOrderSizes = Map.copyOf(symbolOrderSizes);
        }
        if (refreshIntervalMs == null) {
            refreshIntervalMs = DEFAULT_REFRESH_INTERVAL_MS;
        }
        if (refreshIntervalMs < 1L) {
            throw new IllegalArgumentException(
                    "trading.liquidity-bot.refresh-interval-ms must be positive");
        }
        symbols = symbols == null ? List.of() : List.copyOf(symbols);
    }

    /** Returns the configured order size for {@code symbol}, falling back to {@link #orderSize}. */
    public BigDecimal resolveOrderSize(String symbol) {
        return symbolOrderSizes.getOrDefault(symbol, orderSize);
    }
}
