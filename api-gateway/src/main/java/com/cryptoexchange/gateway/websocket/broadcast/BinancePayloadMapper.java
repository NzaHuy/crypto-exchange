package com.cryptoexchange.gateway.websocket.broadcast;

import com.cryptoexchange.common.event.TickerUpdateEvent;
import com.cryptoexchange.common.event.TradeExecutedEvent;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.gateway.websocket.model.BinanceTickerPayload;
import com.cryptoexchange.gateway.websocket.model.BinanceTradePayload;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Pure mapping functions transforming internal domain events into Binance-compatible WebSocket
 * stream names and payload records.
 */
public final class BinancePayloadMapper {

    private static final String TRADE_EVENT_TYPE = "trade";
    private static final String TICKER_EVENT_TYPE = "24hrTicker";
    private static final String TRADE_STREAM_SUFFIX = "@trade";
    private static final String TICKER_STREAM_SUFFIX = "@ticker";

    private BinancePayloadMapper() {}

    /**
     * Resolves all supported public trade stream names for a symbol (Binance format e.g. {@code
     * btcusdt@trade} and canonical delimited format e.g. {@code btc_usdt@trade}).
     *
     * @param symbol trading pair symbol
     * @return immutable list of matching stream identifiers
     */
    public static List<String> toTradeStreams(Symbol symbol) {
        return toCandidateStreams(symbol, TRADE_STREAM_SUFFIX);
    }

    /**
     * Resolves all supported public 24hr ticker stream names for a symbol (Binance format e.g.
     * {@code btcusdt@ticker} and canonical delimited format e.g. {@code btc_usdt@ticker}).
     *
     * @param symbol trading pair symbol
     * @return immutable list of matching stream identifiers
     */
    public static List<String> toTickerStreams(Symbol symbol) {
        return toCandidateStreams(symbol, TICKER_STREAM_SUFFIX);
    }

    /**
     * Converts an internal symbol into Binance wire representation (e.g. "BTC_USDT" -> "BTCUSDT").
     *
     * @param symbol trading pair symbol
     * @return uppercase symbol without delimiters
     */
    public static String toBinanceSymbol(Symbol symbol) {
        Objects.requireNonNull(symbol, "symbol must not be null");
        return symbol.value().replace("_", "").toUpperCase(Locale.ROOT);
    }

    /**
     * Maps an internal {@link TradeExecutedEvent} to {@link BinanceTradePayload}.
     *
     * @param event domain trade event
     * @return Binance trade wire payload
     */
    public static BinanceTradePayload toTradePayload(TradeExecutedEvent event) {
        Objects.requireNonNull(event, "event must not be null");
        long eventTime = event.timestamp().toEpochMilli();
        return new BinanceTradePayload(
                TRADE_EVENT_TYPE,
                eventTime,
                toBinanceSymbol(event.symbol()),
                event.tradeSequence(),
                event.price().toPlainString(),
                event.quantity().toPlainString(),
                eventTime,
                event.maker().isBuy(),
                true);
    }

    /**
     * Maps an internal {@link TickerUpdateEvent} to {@link BinanceTickerPayload}.
     *
     * @param event domain 24hr ticker event
     * @return Binance ticker wire payload
     */
    public static BinanceTickerPayload toTickerPayload(TickerUpdateEvent event) {
        Objects.requireNonNull(event, "event must not be null");
        String openPrice = event.lastPrice().subtract(event.priceChange()).toPlainString();
        return new BinanceTickerPayload(
                TICKER_EVENT_TYPE,
                event.timestamp().toEpochMilli(),
                toBinanceSymbol(event.symbol()),
                event.lastPrice().toPlainString(),
                openPrice,
                event.priceChange().toPlainString(),
                event.priceChangePercent().toPlainString(),
                event.highPrice().toPlainString(),
                event.lowPrice().toPlainString(),
                event.volume().toPlainString(),
                event.quoteVolume().toPlainString());
    }

    private static List<String> toCandidateStreams(Symbol symbol, String suffix) {
        Objects.requireNonNull(symbol, "symbol must not be null");
        String canonical = symbol.value().toLowerCase(Locale.ROOT) + suffix;
        String binance = symbol.value().replace("_", "").toLowerCase(Locale.ROOT) + suffix;
        return List.of(binance, canonical);
    }
}
