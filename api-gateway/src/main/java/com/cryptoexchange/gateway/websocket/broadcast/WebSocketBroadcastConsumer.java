package com.cryptoexchange.gateway.websocket.broadcast;

import com.cryptoexchange.common.constant.KafkaTopicConstants;
import com.cryptoexchange.common.event.CandleUpdateEvent;
import com.cryptoexchange.common.event.DomainEvent;
import com.cryptoexchange.common.event.OrderAcceptedEvent;
import com.cryptoexchange.common.event.OrderCancelledEvent;
import com.cryptoexchange.common.event.OrderExpiredEvent;
import com.cryptoexchange.common.event.OrderRejectedEvent;
import com.cryptoexchange.common.event.OrderTriggeredEvent;
import com.cryptoexchange.common.event.TickerUpdateEvent;
import com.cryptoexchange.common.event.TradeExecutedEvent;
import com.cryptoexchange.gateway.websocket.registry.WebSocketSubscriptionRegistry;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Kafka message consumer listening to trade executions and market data ticker feeds, deserializing
 * polymorphic {@link DomainEvent} contracts per ADR 0005, mapping internal events to
 * Binance-compatible schemas, and broadcasting updates to subscribed WebSocket sessions.
 */
@Component
public class WebSocketBroadcastConsumer {

    private static final Logger log = LoggerFactory.getLogger(WebSocketBroadcastConsumer.class);

    private final WebSocketSubscriptionRegistry subscriptionRegistry;
    private final ObjectMapper objectMapper;

    public WebSocketBroadcastConsumer(
            WebSocketSubscriptionRegistry subscriptionRegistry, ObjectMapper objectMapper) {
        this.subscriptionRegistry =
                Objects.requireNonNull(
                        subscriptionRegistry, "subscriptionRegistry must not be null");
        this.objectMapper =
                Objects.requireNonNull(objectMapper, "objectMapper must not be null").copy();
    }

    /**
     * Consumes executed trade events from Kafka topic {@code trading.trades} and broadcasts to
     * clients subscribed to {@code {symbol}@trade}.
     *
     * @param payload raw JSON payload from Kafka
     */
    @KafkaListener(
            topics = KafkaTopicConstants.TRADES,
            groupId = "${spring.kafka.consumer.group-id:gateway-broadcast}")
    public void consumeTrade(String payload) {
        processEvent(KafkaTopicConstants.TRADES, payload);
    }

    /**
     * Consumes market data ticks from Kafka topic {@code marketdata.ticks}, handles polymorphic
     * events exhaustively, ignores candlestick updates, and broadcasts ticker updates to clients
     * subscribed to {@code {symbol}@ticker}.
     *
     * @param payload raw JSON payload from Kafka
     */
    @KafkaListener(
            topics = KafkaTopicConstants.MARKET_DATA_TICKS,
            groupId = "${spring.kafka.consumer.group-id:gateway-broadcast}")
    public void consumeMarketDataTick(String payload) {
        processEvent(KafkaTopicConstants.MARKET_DATA_TICKS, payload);
    }

    private void processEvent(String topic, String payload) {
        DomainEvent domainEvent = parseDomainEvent(topic, payload);
        if (domainEvent == null) {
            return;
        }
        switch (domainEvent) {
            case TradeExecutedEvent trade -> handleTradeEvent(topic, trade);
            case TickerUpdateEvent ticker -> handleTickerEvent(topic, ticker);
            case CandleUpdateEvent candle -> handleCandleEvent(topic, candle);
            case OrderAcceptedEvent e -> logUnexpectedEvent(topic, e);
            case OrderCancelledEvent e -> logUnexpectedEvent(topic, e);
            case OrderRejectedEvent e -> logUnexpectedEvent(topic, e);
            case OrderExpiredEvent e -> logUnexpectedEvent(topic, e);
            case OrderTriggeredEvent e -> logUnexpectedEvent(topic, e);
        }
    }

    private void handleTradeEvent(String topic, TradeExecutedEvent trade) {
        if (!KafkaTopicConstants.TRADES.equals(topic)) {
            logUnexpectedEvent(topic, trade);
            return;
        }
        broadcastToSubscribers(
                BinancePayloadMapper.toTradeStreams(trade.symbol()),
                () -> BinancePayloadMapper.toTradePayload(trade));
    }

    private void handleTickerEvent(String topic, TickerUpdateEvent ticker) {
        if (!KafkaTopicConstants.MARKET_DATA_TICKS.equals(topic)) {
            logUnexpectedEvent(topic, ticker);
            return;
        }
        broadcastToSubscribers(
                BinancePayloadMapper.toTickerStreams(ticker.symbol()),
                () -> BinancePayloadMapper.toTickerPayload(ticker));
    }

    private static void handleCandleEvent(String topic, CandleUpdateEvent candle) {
        if (KafkaTopicConstants.MARKET_DATA_TICKS.equals(topic)) {
            log.trace("Ignoring candle update event on topic {}", topic);
            return;
        }
        logUnexpectedEvent(topic, candle);
    }

    private DomainEvent parseDomainEvent(String topic, String payload) {
        if (payload == null || payload.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(payload, DomainEvent.class);
        } catch (Exception e) {
            // Omit raw payload to avoid logging sensitive userId/orderId/fee fields from trade
            // events
            log.warn(
                    "Failed to deserialize event on topic {} (payloadLength={}): {}",
                    topic,
                    payload.length(),
                    e.getMessage(),
                    e);
            return null;
        }
    }

    private <T> void broadcastToSubscribers(
            List<String> candidateStreams, Supplier<T> payloadSupplier) {
        T wirePayload = null;
        for (String stream : candidateStreams) {
            if (subscriptionRegistry.hasSubscribers(stream)) {
                if (wirePayload == null) {
                    wirePayload = payloadSupplier.get();
                }
                subscriptionRegistry.broadcast(stream, wirePayload);
            } else {
                log.trace("Skipping broadcast for {}; no active subscribers", stream);
            }
        }
    }

    private static void logUnexpectedEvent(String topic, DomainEvent event) {
        log.debug(
                "Ignoring unexpected event type {} on topic {}",
                event.getClass().getSimpleName(),
                topic);
    }
}
