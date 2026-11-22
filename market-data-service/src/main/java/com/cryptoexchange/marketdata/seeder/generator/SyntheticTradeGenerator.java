package com.cryptoexchange.marketdata.seeder.generator;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.seeder.dto.BinanceHistoricalKline;
import com.cryptoexchange.marketdata.seeder.model.SyntheticTrade;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Decomposes 1-minute historical candlestick data into 4 deterministic synthetic trades to
 * accurately reconstruct Open, High, Low, Close, and Volume in TimescaleDB continuous aggregates.
 */
@Component
public class SyntheticTradeGenerator {

    private static final int SCALE = 8;
    private static final BigDecimal FOUR = BigDecimal.valueOf(4);
    private static final BigDecimal THREE = BigDecimal.valueOf(3);

    /**
     * Decomposes a single historical kline into 4 synthetic trades.
     *
     * @param symbol canonical trading pair
     * @param kline parsed Binance kline
     * @return immutable list of 4 synthetic trades
     */
    public List<SyntheticTrade> generate(Symbol symbol, BinanceHistoricalKline kline) {
        Objects.requireNonNull(symbol, "symbol must not be null");
        Objects.requireNonNull(kline, "kline must not be null");

        long openTimeMs = kline.openTime().toEpochMilli();
        boolean isGreen = kline.closePrice().compareTo(kline.openPrice()) >= 0;

        // Base quantities with floor rounding
        BigDecimal baseQty = kline.volume().divide(FOUR, SCALE, RoundingMode.DOWN);
        BigDecimal lastQty = kline.volume().subtract(baseQty.multiply(THREE));

        BigDecimal baseQuoteQty = kline.quoteVolume().divide(FOUR, SCALE, RoundingMode.DOWN);
        BigDecimal lastQuoteQty = kline.quoteVolume().subtract(baseQuoteQty.multiply(THREE));

        List<SyntheticTrade> trades = new ArrayList<>(4);

        // Trade 0: Open (0s)
        trades.add(
                createTrade(
                        symbol,
                        openTimeMs,
                        0,
                        kline.openTime(),
                        kline.openPrice(),
                        baseQty,
                        baseQuoteQty,
                        isGreen ? OrderSide.BUY : OrderSide.SELL));

        // Trade 1: First Extreme (15s) -> Low if green, High if red
        Instant time1 = kline.openTime().plusSeconds(15);
        BigDecimal price1 = isGreen ? kline.lowPrice() : kline.highPrice();
        OrderSide side1 = isGreen ? OrderSide.SELL : OrderSide.BUY;
        trades.add(createTrade(symbol, openTimeMs, 1, time1, price1, baseQty, baseQuoteQty, side1));

        // Trade 2: Second Extreme (30s) -> High if green, Low if red
        Instant time2 = kline.openTime().plusSeconds(30);
        BigDecimal price2 = isGreen ? kline.highPrice() : kline.lowPrice();
        OrderSide side2 = isGreen ? OrderSide.BUY : OrderSide.SELL;
        trades.add(createTrade(symbol, openTimeMs, 2, time2, price2, baseQty, baseQuoteQty, side2));

        // Trade 3: Close (59s) -> receives remainder quantities
        Instant time3 = kline.openTime().plusSeconds(59);
        trades.add(
                createTrade(
                        symbol,
                        openTimeMs,
                        3,
                        time3,
                        kline.closePrice(),
                        lastQty,
                        lastQuoteQty,
                        isGreen ? OrderSide.BUY : OrderSide.SELL));

        return List.copyOf(trades);
    }

    /** Batch converts a list of historical klines into synthetic trades. */
    public List<SyntheticTrade> generateAll(Symbol symbol, List<BinanceHistoricalKline> klines) {
        Objects.requireNonNull(symbol, "symbol must not be null");
        Objects.requireNonNull(klines, "klines must not be null");

        List<SyntheticTrade> allTrades = new ArrayList<>(klines.size() * 4);
        for (BinanceHistoricalKline kline : klines) {
            allTrades.addAll(generate(symbol, kline));
        }
        return List.copyOf(allTrades);
    }

    private SyntheticTrade createTrade(
            Symbol symbol,
            long openTimeMs,
            int subIndex,
            Instant executedAt,
            BigDecimal price,
            BigDecimal quantity,
            BigDecimal quoteQuantity,
            OrderSide makerSide) {
        long sequence = (openTimeMs / 1000L) * 10L + subIndex;
        UUID tradeId =
                UUID.nameUUIDFromBytes(
                        (symbol.value() + ":" + openTimeMs + ":" + subIndex)
                                .getBytes(StandardCharsets.UTF_8));

        return new SyntheticTrade(
                executedAt, tradeId, sequence, symbol, price, quantity, quoteQuantity, makerSide);
    }
}
