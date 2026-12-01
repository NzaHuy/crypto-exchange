package com.cryptoexchange.gateway.websocket.broadcast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.event.TickerUpdateEvent;
import com.cryptoexchange.common.event.TradeExecutedEvent;
import com.cryptoexchange.common.event.TradeParticipant;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.gateway.websocket.model.BinanceTickerPayload;
import com.cryptoexchange.gateway.websocket.model.BinanceTradePayload;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BinancePayloadMapperTest {

    @Test
    @DisplayName("Should convert symbols to trade stream candidate names")
    void toTradeStreams_shouldReturnBinanceAndCanonicalStreamNames() {
        assertThat(BinancePayloadMapper.toTradeStreams(Symbol.of("BTC_USDT")))
                .containsExactly("btcusdt@trade", "btc_usdt@trade");
        assertThat(BinancePayloadMapper.toTradeStreams(Symbol.of("ETH_USDT")))
                .containsExactly("ethusdt@trade", "eth_usdt@trade");

        assertThatThrownBy(() -> BinancePayloadMapper.toTradeStreams(null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("Should convert symbols to ticker stream candidate names")
    void toTickerStreams_shouldReturnBinanceAndCanonicalStreamNames() {
        assertThat(BinancePayloadMapper.toTickerStreams(Symbol.of("BTC_USDT")))
                .containsExactly("btcusdt@ticker", "btc_usdt@ticker");
        assertThat(BinancePayloadMapper.toTickerStreams(Symbol.of("ETH_USDT")))
                .containsExactly("ethusdt@ticker", "eth_usdt@ticker");

        assertThatThrownBy(() -> BinancePayloadMapper.toTickerStreams(null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("Should convert symbols to Binance uppercase wire format")
    void toBinanceSymbol_shouldReturnUppercaseSymbolWithoutDelimiters() {
        assertThat(BinancePayloadMapper.toBinanceSymbol(Symbol.of("BTC_USDT")))
                .isEqualTo("BTCUSDT");
        assertThat(BinancePayloadMapper.toBinanceSymbol(Symbol.of("ETH_USDT")))
                .isEqualTo("ETHUSDT");

        assertThatThrownBy(() -> BinancePayloadMapper.toBinanceSymbol(null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("Should map TradeExecutedEvent with buyer maker to BinanceTradePayload")
    void toTradePayload_buyerMaker_shouldMapCorrectly() {
        Instant now = Instant.ofEpochMilli(1700000000123L);
        TradeParticipant makerBuyer =
                new TradeParticipant(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        OrderSide.BUY,
                        BigDecimal.ZERO,
                        "USDT",
                        OrderStatus.FILLED,
                        new BigDecimal("0.75000"),
                        new BigDecimal("60000.50"),
                        BigDecimal.ZERO);
        TradeParticipant takerSeller =
                new TradeParticipant(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        OrderSide.SELL,
                        BigDecimal.ZERO,
                        "USDT",
                        OrderStatus.FILLED,
                        new BigDecimal("0.75000"),
                        new BigDecimal("60000.50"),
                        BigDecimal.ZERO);

        TradeExecutedEvent event =
                new TradeExecutedEvent(
                        UUID.randomUUID(),
                        now,
                        "trace-1",
                        UUID.randomUUID(),
                        "BTC_USDT",
                        new BigDecimal("60000.50"),
                        new BigDecimal("0.75000"),
                        1050L,
                        makerBuyer,
                        takerSeller);

        BinanceTradePayload payload = BinancePayloadMapper.toTradePayload(event);

        assertThat(payload.eventType()).isEqualTo("trade");
        assertThat(payload.eventTime()).isEqualTo(1700000000123L);
        assertThat(payload.symbol()).isEqualTo("BTCUSDT");
        assertThat(payload.tradeId()).isEqualTo(1050L);
        assertThat(payload.price()).isEqualTo("60000.50");
        assertThat(payload.quantity()).isEqualTo("0.75000");
        assertThat(payload.tradeTime()).isEqualTo(1700000000123L);
        assertThat(payload.isBuyerMaker()).isTrue();
        assertThat(payload.isBestPriceMatch()).isTrue();

        assertThatThrownBy(() -> BinancePayloadMapper.toTradePayload(null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("Should map TradeExecutedEvent with seller maker to BinanceTradePayload")
    void toTradePayload_sellerMaker_shouldMapCorrectly() {
        Instant now = Instant.ofEpochMilli(1700000000500L);
        TradeParticipant makerSeller =
                new TradeParticipant(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        OrderSide.SELL,
                        BigDecimal.ZERO,
                        "USDT",
                        OrderStatus.FILLED,
                        new BigDecimal("1.50000"),
                        new BigDecimal("61000.00"),
                        BigDecimal.ZERO);
        TradeParticipant takerBuyer =
                new TradeParticipant(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        OrderSide.BUY,
                        BigDecimal.ZERO,
                        "USDT",
                        OrderStatus.FILLED,
                        new BigDecimal("1.50000"),
                        new BigDecimal("61000.00"),
                        BigDecimal.ZERO);

        TradeExecutedEvent event =
                new TradeExecutedEvent(
                        UUID.randomUUID(),
                        now,
                        "trace-2",
                        UUID.randomUUID(),
                        "ETH_USDT",
                        new BigDecimal("61000.00"),
                        new BigDecimal("1.50000"),
                        2001L,
                        makerSeller,
                        takerBuyer);

        BinanceTradePayload payload = BinancePayloadMapper.toTradePayload(event);

        assertThat(payload.eventType()).isEqualTo("trade");
        assertThat(payload.symbol()).isEqualTo("ETHUSDT");
        assertThat(payload.tradeId()).isEqualTo(2001L);
        assertThat(payload.isBuyerMaker()).isFalse();
    }

    @Test
    @DisplayName("Should map TickerUpdateEvent to BinanceTickerPayload")
    void toTickerPayload_shouldMapCorrectly() {
        Instant now = Instant.ofEpochMilli(1700000005000L);
        TickerUpdateEvent event =
                new TickerUpdateEvent(
                        UUID.randomUUID(),
                        now,
                        "trace-3",
                        "BTC_USDT",
                        new BigDecimal("65000.00"),
                        new BigDecimal("1500.00"),
                        new BigDecimal("2.36"),
                        new BigDecimal("66000.00"),
                        new BigDecimal("63500.00"),
                        new BigDecimal("12345.678"),
                        new BigDecimal("802469070.00"));

        BinanceTickerPayload payload = BinancePayloadMapper.toTickerPayload(event);

        assertThat(payload.eventType()).isEqualTo("24hrTicker");
        assertThat(payload.eventTime()).isEqualTo(1700000005000L);
        assertThat(payload.symbol()).isEqualTo("BTCUSDT");
        assertThat(payload.lastPrice()).isEqualTo("65000.00");
        assertThat(payload.openPrice()).isEqualTo("63500.00");
        assertThat(payload.priceChange()).isEqualTo("1500.00");
        assertThat(payload.priceChangePercent()).isEqualTo("2.36");
        assertThat(payload.highPrice()).isEqualTo("66000.00");
        assertThat(payload.lowPrice()).isEqualTo("63500.00");
        assertThat(payload.volume()).isEqualTo("12345.678");
        assertThat(payload.quoteVolume()).isEqualTo("802469070.00");

        assertThatThrownBy(() -> BinancePayloadMapper.toTickerPayload(null))
                .isInstanceOf(NullPointerException.class);
    }
}
