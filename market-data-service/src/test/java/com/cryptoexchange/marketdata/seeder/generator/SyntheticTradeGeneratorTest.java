package com.cryptoexchange.marketdata.seeder.generator;

import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.seeder.dto.BinanceHistoricalKline;
import com.cryptoexchange.marketdata.seeder.model.SyntheticTrade;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SyntheticTradeGeneratorTest {

    private final SyntheticTradeGenerator generator = new SyntheticTradeGenerator();
    private final Symbol btcSymbol = Symbol.of("BTC_USDT");

    @Test
    @DisplayName("Should decompose green candle into 4 synthetic trades preserving OHLC and sides")
    void shouldDecomposeGreenCandle() {
        Instant open = Instant.ofEpochMilli(1700000000000L);
        Instant close = Instant.ofEpochMilli(1700000059999L);
        BinanceHistoricalKline kline =
                new BinanceHistoricalKline(
                        open,
                        new BigDecimal("35000.00"), // Open
                        new BigDecimal("35500.00"), // High
                        new BigDecimal("34900.00"), // Low
                        new BigDecimal("35400.00"), // Close (Green: Close >= Open)
                        new BigDecimal("4.00000000"), // Volume
                        close,
                        new BigDecimal("140800.00000000"), // QuoteVolume
                        10);

        List<SyntheticTrade> trades = generator.generate(btcSymbol, kline);

        assertThat(trades).hasSize(4);

        // Trade 0: Open
        SyntheticTrade t0 = trades.get(0);
        assertThat(t0.executedAt()).isEqualTo(open);
        assertThat(t0.price()).isEqualByComparingTo("35000.00");
        assertThat(t0.makerSide()).isEqualTo(OrderSide.BUY);
        assertThat(t0.tradeSequence()).isEqualTo(17000000000L);

        // Trade 1: Low
        SyntheticTrade t1 = trades.get(1);
        assertThat(t1.executedAt()).isEqualTo(open.plusSeconds(15));
        assertThat(t1.price()).isEqualByComparingTo("34900.00");
        assertThat(t1.makerSide()).isEqualTo(OrderSide.SELL);
        assertThat(t1.tradeSequence()).isEqualTo(17000000001L);

        // Trade 2: High
        SyntheticTrade t2 = trades.get(2);
        assertThat(t2.executedAt()).isEqualTo(open.plusSeconds(30));
        assertThat(t2.price()).isEqualByComparingTo("35500.00");
        assertThat(t2.makerSide()).isEqualTo(OrderSide.BUY);
        assertThat(t2.tradeSequence()).isEqualTo(17000000002L);

        // Trade 3: Close
        SyntheticTrade t3 = trades.get(3);
        assertThat(t3.executedAt()).isEqualTo(open.plusSeconds(59));
        assertThat(t3.price()).isEqualByComparingTo("35400.00");
        assertThat(t3.makerSide()).isEqualTo(OrderSide.BUY);
        assertThat(t3.tradeSequence()).isEqualTo(17000000003L);
    }

    @Test
    @DisplayName("Should decompose red candle into 4 synthetic trades preserving High before Low")
    void shouldDecomposeRedCandle() {
        Instant open = Instant.ofEpochMilli(1700000000000L);
        Instant close = Instant.ofEpochMilli(1700000059999L);
        BinanceHistoricalKline kline =
                new BinanceHistoricalKline(
                        open,
                        new BigDecimal("35400.00"), // Open
                        new BigDecimal("35500.00"), // High
                        new BigDecimal("34900.00"), // Low
                        new BigDecimal("35000.00"), // Close (Red: Close < Open)
                        new BigDecimal("4.00000000"),
                        close,
                        new BigDecimal("140800.00000000"),
                        10);

        List<SyntheticTrade> trades = generator.generate(btcSymbol, kline);

        assertThat(trades).hasSize(4);

        // Trade 0: Open
        assertThat(trades.get(0).price()).isEqualByComparingTo("35400.00");
        assertThat(trades.get(0).makerSide()).isEqualTo(OrderSide.SELL);

        // Trade 1: High
        assertThat(trades.get(1).price()).isEqualByComparingTo("35500.00");
        assertThat(trades.get(1).makerSide()).isEqualTo(OrderSide.BUY);

        // Trade 2: Low
        assertThat(trades.get(2).price()).isEqualByComparingTo("34900.00");
        assertThat(trades.get(2).makerSide()).isEqualTo(OrderSide.SELL);

        // Trade 3: Close
        assertThat(trades.get(3).price()).isEqualByComparingTo("35000.00");
        assertThat(trades.get(3).makerSide()).isEqualTo(OrderSide.SELL);
    }

    @Test
    @DisplayName("Should preserve volume and quote volume to exact Satoshi without remainder loss")
    void shouldPreserveExactVolumeWithoutLoss() {
        Instant open = Instant.ofEpochMilli(1700000000000L);
        Instant close = Instant.ofEpochMilli(1700000059999L);
        // Odd volume: 0.00000007 / 4 = 0.00000001 each with 0.00000004 remainder
        BigDecimal oddVolume = new BigDecimal("0.00000007");
        BigDecimal oddQuoteVolume = new BigDecimal("0.00000011");

        BinanceHistoricalKline kline =
                new BinanceHistoricalKline(
                        open,
                        new BigDecimal("100"),
                        new BigDecimal("100"),
                        new BigDecimal("100"),
                        new BigDecimal("100"),
                        oddVolume,
                        close,
                        oddQuoteVolume,
                        1);

        List<SyntheticTrade> trades = generator.generate(btcSymbol, kline);

        BigDecimal sumVolume = BigDecimal.ZERO;
        BigDecimal sumQuoteVolume = BigDecimal.ZERO;
        for (SyntheticTrade trade : trades) {
            sumVolume = sumVolume.add(trade.quantity());
            sumQuoteVolume = sumQuoteVolume.add(trade.quoteQuantity());
        }

        assertThat(sumVolume).isEqualByComparingTo(oddVolume);
        assertThat(sumQuoteVolume).isEqualByComparingTo(oddQuoteVolume);
    }

    @Test
    @DisplayName("Should generate deterministic UUID trade IDs")
    void shouldGenerateDeterministicTradeIds() {
        Instant open = Instant.ofEpochMilli(1700000000000L);
        Instant close = Instant.ofEpochMilli(1700000059999L);
        BinanceHistoricalKline kline =
                new BinanceHistoricalKline(
                        open,
                        new BigDecimal("100"),
                        new BigDecimal("100"),
                        new BigDecimal("100"),
                        new BigDecimal("100"),
                        BigDecimal.ONE,
                        close,
                        BigDecimal.ONE,
                        1);

        List<SyntheticTrade> firstRun = generator.generate(btcSymbol, kline);
        List<SyntheticTrade> secondRun = generator.generate(btcSymbol, kline);

        for (int i = 0; i < 4; i++) {
            assertThat(firstRun.get(i).tradeId()).isEqualTo(secondRun.get(i).tradeId());
        }

        // Different symbol produces different trade IDs
        Symbol ethSymbol = Symbol.of("ETH_USDT");
        List<SyntheticTrade> ethTrades = generator.generate(ethSymbol, kline);
        assertThat(ethTrades.get(0).tradeId()).isNotEqualTo(firstRun.get(0).tradeId());
    }

    @Test
    @DisplayName("Should batch generate all trades across multiple klines")
    void shouldBatchGenerateAllTrades() {
        Instant open1 = Instant.ofEpochMilli(1700000000000L);
        Instant open2 = Instant.ofEpochMilli(1700000060000L);
        BinanceHistoricalKline k1 =
                new BinanceHistoricalKline(
                        open1,
                        new BigDecimal("100"),
                        new BigDecimal("100"),
                        new BigDecimal("100"),
                        new BigDecimal("100"),
                        BigDecimal.ONE,
                        open1.plusSeconds(59),
                        BigDecimal.ONE,
                        1);
        BinanceHistoricalKline k2 =
                new BinanceHistoricalKline(
                        open2,
                        new BigDecimal("101"),
                        new BigDecimal("101"),
                        new BigDecimal("101"),
                        new BigDecimal("101"),
                        BigDecimal.ONE,
                        open2.plusSeconds(59),
                        BigDecimal.ONE,
                        1);

        List<SyntheticTrade> all = generator.generateAll(btcSymbol, List.of(k1, k2));
        assertThat(all).hasSize(8);
        assertThat(all.get(0).tradeSequence()).isEqualTo(17000000000L);
        assertThat(all.get(7).tradeSequence()).isEqualTo(17000000603L);
    }
}
