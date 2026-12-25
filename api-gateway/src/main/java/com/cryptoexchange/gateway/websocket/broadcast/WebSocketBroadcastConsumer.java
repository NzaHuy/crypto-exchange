package com.cryptoexchange.gateway.websocket.broadcast;

import com.cryptoexchange.common.constant.KafkaTopicConstants;
import com.cryptoexchange.common.event.BalanceUpdatedEvent;
import com.cryptoexchange.common.event.CandleUpdateEvent;
import com.cryptoexchange.common.event.DepthUpdateEvent;
import com.cryptoexchange.common.event.DomainEvent;
import com.cryptoexchange.common.event.OrderAcceptedEvent;
import com.cryptoexchange.common.event.OrderCancelledEvent;
import com.cryptoexchange.common.event.OrderExpiredEvent;
import com.cryptoexchange.common.event.OrderRejectedEvent;
import com.cryptoexchange.common.event.OrderTriggeredEvent;
import com.cryptoexchange.common.event.TickerUpdateEvent;
import com.cryptoexchange.common.event.TradeExecutedEvent;
import com.cryptoexchange.common.event.TradeParticipant;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.gateway.websocket.registry.WebSocketSubscriptionRegistry;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Consumes trade and market data events and broadcasts Binance-compatible updates to subscribed
 * WebSocket sessions.
 */
@Component
public class WebSocketBroadcastConsumer {

    private static final Logger log = LoggerFactory.getLogger(WebSocketBroadcastConsumer.class);

    private final WebSocketSubscriptionRegistry subscriptionRegistry;
    private final ObjectMapper objectMapper;
    private final Map<Symbol, Long> lastDepthUpdateIds = new ConcurrentHashMap<>();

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
    @KafkaListener(topics = KafkaTopicConstants.TRADES)
    public void consumeTrade(String payload) {
        String topic = KafkaTopicConstants.TRADES;
        DomainEvent event = parseDomainEvent(topic, payload);
        if (event instanceof TradeExecutedEvent trade) {
            broadcastToSubscribers(
                    BinancePayloadMapper.toTradeStreams(trade.symbol()),
                    () -> BinancePayloadMapper.toTradePayload(trade));
            broadcastTradeParticipant(trade, trade.maker(), true);
            broadcastTradeParticipant(trade, trade.taker(), false);
        } else if (event != null) {
            logUnexpectedEvent(topic, event);
        }
    }

    /**
     * Consumes order lifecycle events from Kafka topic {@code trading.order-events} and pushes
     * user-scoped updates to authenticated sessions subscribed to {@code account@order}.
     *
     * @param payload raw JSON payload from Kafka
     */
    @KafkaListener(topics = KafkaTopicConstants.ORDER_EVENTS)
    public void consumeOrderEvent(String payload) {
        String topic = KafkaTopicConstants.ORDER_EVENTS;
        switch (parseDomainEvent(topic, payload)) {
            case null -> {}
            case OrderAcceptedEvent accepted ->
                    subscriptionRegistry.broadcastUser(
                            accepted.userId().toString(),
                            PrivatePayloadMapper.ACCOUNT_ORDER_STREAM,
                            PrivatePayloadMapper.toOrderPayload(accepted));
            case OrderTriggeredEvent triggered ->
                    subscriptionRegistry.broadcastUser(
                            triggered.userId().toString(),
                            PrivatePayloadMapper.ACCOUNT_ORDER_STREAM,
                            PrivatePayloadMapper.toOrderPayload(triggered));
            case OrderCancelledEvent cancelled ->
                    subscriptionRegistry.broadcastUser(
                            cancelled.userId().toString(),
                            PrivatePayloadMapper.ACCOUNT_ORDER_STREAM,
                            PrivatePayloadMapper.toOrderPayload(cancelled));
            case OrderExpiredEvent expired ->
                    subscriptionRegistry.broadcastUser(
                            expired.userId().toString(),
                            PrivatePayloadMapper.ACCOUNT_ORDER_STREAM,
                            PrivatePayloadMapper.toOrderPayload(expired));
            case OrderRejectedEvent rejected ->
                    subscriptionRegistry.broadcastUser(
                            rejected.userId().toString(),
                            PrivatePayloadMapper.ACCOUNT_ORDER_STREAM,
                            PrivatePayloadMapper.toOrderPayload(rejected));
            case TradeExecutedEvent e -> logUnexpectedEvent(topic, e);
            case TickerUpdateEvent e -> logUnexpectedEvent(topic, e);
            case CandleUpdateEvent e -> logUnexpectedEvent(topic, e);
            case DepthUpdateEvent e -> logUnexpectedEvent(topic, e);
            case BalanceUpdatedEvent e -> logUnexpectedEvent(topic, e);
        }
    }

    /**
     * Consumes authoritative post-commit balance updates from Kafka topic {@code
     * wallet.balance-events} and pushes user-scoped snapshots to authenticated sessions subscribed
     * to {@code account@balance}.
     *
     * @param payload raw JSON payload from Kafka
     */
    @KafkaListener(topics = KafkaTopicConstants.BALANCE_EVENTS)
    public void consumeBalanceEvent(String payload) {
        String topic = KafkaTopicConstants.BALANCE_EVENTS;
        DomainEvent event = parseDomainEvent(topic, payload);
        if (event instanceof BalanceUpdatedEvent balance) {
            subscriptionRegistry.broadcastUser(
                    balance.userId().toString(),
                    PrivatePayloadMapper.ACCOUNT_BALANCE_STREAM,
                    PrivatePayloadMapper.toBalancePayload(balance));
        } else if (event != null) {
            logUnexpectedEvent(topic, event);
        }
    }

    private void broadcastTradeParticipant(
            TradeExecutedEvent trade, TradeParticipant participant, boolean isMaker) {
        subscriptionRegistry.broadcastUser(
                participant.userId().toString(),
                PrivatePayloadMapper.ACCOUNT_ORDER_STREAM,
                PrivatePayloadMapper.toOrderPayload(trade, participant, isMaker));
    }

    /**
     * Consumes ticker, candlestick, and depth updates from Kafka topic {@code marketdata.ticks}.
     *
     * @param payload raw JSON payload from Kafka
     */
    @KafkaListener(topics = KafkaTopicConstants.MARKET_DATA_TICKS)
    public void consumeMarketDataTick(String payload) {
        String topic = KafkaTopicConstants.MARKET_DATA_TICKS;
        switch (parseDomainEvent(topic, payload)) {
            case null -> {}
            case TickerUpdateEvent ticker ->
                    broadcastToSubscribers(
                            BinancePayloadMapper.toTickerStreams(ticker.symbol()),
                            () -> BinancePayloadMapper.toTickerPayload(ticker));
            case CandleUpdateEvent candle ->
                    broadcastToSubscribers(
                            BinancePayloadMapper.toKlineStreams(candle.symbol(), candle.interval()),
                            () -> BinancePayloadMapper.toKlinePayload(candle));
            case DepthUpdateEvent depth -> broadcastDepth(depth);
            case TradeExecutedEvent e -> logUnexpectedEvent(topic, e);
            case OrderAcceptedEvent e -> logUnexpectedEvent(topic, e);
            case OrderCancelledEvent e -> logUnexpectedEvent(topic, e);
            case OrderRejectedEvent e -> logUnexpectedEvent(topic, e);
            case OrderExpiredEvent e -> logUnexpectedEvent(topic, e);
            case OrderTriggeredEvent e -> logUnexpectedEvent(topic, e);
            case BalanceUpdatedEvent e -> logUnexpectedEvent(topic, e);
        }
    }

    private void broadcastDepth(DepthUpdateEvent depth) {
        lastDepthUpdateIds.compute(
                depth.symbol(),
                (symbol, previousId) -> {
                    if (previousId != null && depth.lastUpdateId() <= previousId) {
                        return previousId;
                    }
                    broadcastToSubscribers(
                            BinancePayloadMapper.toDepthStreams(symbol),
                            () -> BinancePayloadMapper.toDepthPayload(depth));
                    return depth.lastUpdateId();
                });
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
