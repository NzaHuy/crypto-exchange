package com.cryptoexchange.trading.kafka;

import com.cryptoexchange.common.command.CancelOrderCommand;
import com.cryptoexchange.common.command.OrderCommand;
import com.cryptoexchange.common.command.PlaceOrderCommand;
import com.cryptoexchange.common.constant.KafkaTopicConstants;
import com.cryptoexchange.common.enums.CancellationReason;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.event.OrderAcceptedEvent;
import com.cryptoexchange.common.event.OrderCancelledEvent;
import com.cryptoexchange.common.event.OrderTriggeredEvent;
import com.cryptoexchange.common.event.TradeExecutedEvent;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.common.util.FixedPoint;
import com.cryptoexchange.trading.domain.TradingPair;
import com.cryptoexchange.trading.domain.TradingPairStatus;
import com.cryptoexchange.trading.engine.EngineLifecycleState;
import com.cryptoexchange.trading.engine.MatchResult;
import com.cryptoexchange.trading.engine.MatchingEngine;
import com.cryptoexchange.trading.health.EngineReadinessIndicator;
import com.cryptoexchange.trading.orderbook.Order;
import com.cryptoexchange.trading.orderbook.OrderBook;
import com.cryptoexchange.trading.orderbook.StopOrderBook;
import com.cryptoexchange.trading.repository.TradingPairRepository;
import com.cryptoexchange.trading.snapshot.MatchingEngineSnapshot;
import com.cryptoexchange.trading.snapshot.SnapshotService;
import jakarta.annotation.PreDestroy;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ConsumerSeekAware;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

/**
 * Kafka consumer coordinator for incoming trading commands.
 *
 * <p>Enforces strict Price-Time Priority by processing order commands per symbol. Manages recovery
 * lifecycle (RECOVERY vs ACTIVE), seeks Kafka consumer partitions to snapshotOffset + 1 on startup,
 * suppresses outgoing domain events during replay, and triggers periodic snapshots.
 */
@Component
public class OrderCommandConsumer implements ConsumerSeekAware {

    private static final Logger log = LoggerFactory.getLogger(OrderCommandConsumer.class);

    private final SnapshotService snapshotService;
    private final EngineReadinessIndicator readinessIndicator;
    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final TradingPairRepository tradingPairRepository;
    private final long snapshotInterval;

    private final ConcurrentHashMap<Symbol, MatchingEngine> engines = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Symbol, Long> engineSnapshotOffsets = new ConcurrentHashMap<>();

    private volatile EngineLifecycleState state = EngineLifecycleState.RECOVERY;
    private final AtomicLong processedCommands = new AtomicLong(0L);
    private final AtomicLong lastProcessedOffset = new AtomicLong(-1L);
    private final AtomicLong highWatermark = new AtomicLong(-1L);

    public OrderCommandConsumer(
            SnapshotService snapshotService,
            EngineReadinessIndicator readinessIndicator,
            KafkaTemplate<String, Object> kafkaTemplate,
            TradingPairRepository tradingPairRepository,
            @Value("${trading.snapshot.interval-commands:10000}") long snapshotInterval) {
        this.snapshotService =
                Objects.requireNonNull(snapshotService, "snapshotService must not be null");
        this.readinessIndicator =
                Objects.requireNonNull(readinessIndicator, "readinessIndicator must not be null");
        this.kafkaTemplate = kafkaTemplate;
        this.tradingPairRepository = tradingPairRepository;
        this.snapshotInterval = snapshotInterval;
    }

    public EngineLifecycleState getState() {
        return state;
    }

    public void setState(EngineLifecycleState state) {
        this.state = state;
    }

    public long getProcessedCommands() {
        return processedCommands.get();
    }

    public long getLastProcessedOffset() {
        return lastProcessedOffset.get();
    }

    public long getHighWatermark() {
        return highWatermark.get();
    }

    public void setHighWatermark(long watermark) {
        this.highWatermark.set(watermark);
    }

    public MatchingEngine getOrCreateEngine(Symbol symbol) {
        return engines.computeIfAbsent(
                symbol,
                s -> {
                    OrderBook orderBook = new OrderBook(s);
                    StopOrderBook stopOrderBook = new StopOrderBook(s);
                    MatchingEngine engine =
                            new MatchingEngine(s, orderBook, stopOrderBook, 0L, 0L, 0L, 500L, 1000);
                    Optional<MatchingEngineSnapshot> snapshotOpt = snapshotService.loadSnapshot(s);
                    if (snapshotOpt.isPresent()) {
                        MatchingEngineSnapshot snapshot = snapshotOpt.get();
                        engine.restoreFromSnapshot(snapshot);
                        engineSnapshotOffsets.put(s, snapshot.lastKafkaOffset());
                        log.info(
                                "Restored engine for {} from snapshot at offset {}",
                                s,
                                snapshot.lastKafkaOffset());
                    }
                    return engine;
                });
    }

    @Override
    public void onPartitionsAssigned(
            Map<TopicPartition, Long> assignments, ConsumerSeekCallback callback) {
        log.info("Partitions assigned: {}", assignments.keySet());
        this.state = EngineLifecycleState.RECOVERY;
        this.readinessIndicator.setReady(false, "RECOVERY: Engine is recovering state from Kafka");

        // Preload active symbols from repository if available
        if (tradingPairRepository != null) {
            try {
                List<TradingPair> pairs =
                        tradingPairRepository.findByStatusOrderBySymbolAsc(
                                TradingPairStatus.TRADING);
                for (TradingPair pair : pairs) {
                    getOrCreateEngine(Symbol.of(pair.getSymbol()));
                }
            } catch (Exception e) {
                log.warn("Could not preload trading pairs from repository: {}", e.getMessage());
            }
        }

        // Seek each assigned partition based on stored snapshot offsets
        for (TopicPartition partition : assignments.keySet()) {
            long minResumeOffset = Long.MAX_VALUE;
            boolean anySnapshotFound = false;

            for (Map.Entry<Symbol, Long> entry : engineSnapshotOffsets.entrySet()) {
                anySnapshotFound = true;
                minResumeOffset = Math.min(minResumeOffset, entry.getValue() + 1);
            }

            if (anySnapshotFound && minResumeOffset != Long.MAX_VALUE) {
                log.info("Seeking partition {} to resume offset {}", partition, minResumeOffset);
                callback.seek(partition.topic(), partition.partition(), minResumeOffset);
            } else {
                log.info("No snapshots found. Seeking partition {} to beginning", partition);
                callback.seekToBeginning(partition.topic(), partition.partition());
            }
        }
    }

    @KafkaListener(
            topics = KafkaTopicConstants.ORDER_COMMANDS,
            groupId = "${trading.kafka.consumer.group-id:matching-engine-group}",
            containerFactory = "orderCommandKafkaListenerContainerFactory")
    public void onMessage(
            ConsumerRecord<String, OrderCommand> record,
            Acknowledgment ack,
            Consumer<?, ?> consumer) {
        long offset = record.offset();
        OrderCommand command = record.value();

        if (command == null) {
            log.warn("Received null OrderCommand at offset {}", offset);
            if (ack != null) {
                ack.acknowledge();
            }
            return;
        }

        // Initialize High Watermark on first message if needed
        if (highWatermark.get() < 0 && consumer != null) {
            try {
                Map<TopicPartition, Long> endOffsets = consumer.endOffsets(consumer.assignment());
                long maxEnd =
                        endOffsets.values().stream().mapToLong(Long::longValue).max().orElse(0L);
                highWatermark.set(maxEnd);
                log.info("Initialized Kafka high watermark to offset {}", maxEnd);
            } catch (Exception e) {
                log.warn("Could not query consumer endOffsets: {}", e.getMessage());
            }
        }

        // Transition to ACTIVE once reaching High Watermark
        if (this.state == EngineLifecycleState.RECOVERY) {
            if (highWatermark.get() >= 0 && offset >= highWatermark.get() - 1) {
                this.state = EngineLifecycleState.ACTIVE;
                this.readinessIndicator.setReady(true, "ACTIVE: Engine ready at offset " + offset);
                log.info(
                        "Matching engine transitioned from RECOVERY to ACTIVE at offset {}",
                        offset);
            }
        }

        // Skip if this message was already included in a prior snapshot
        Long snapshotOffset = engineSnapshotOffsets.get(command.symbol());
        if (snapshotOffset != null && offset <= snapshotOffset) {
            log.debug(
                    "Skipping message at offset {} for {} (already in snapshot at offset {})",
                    offset,
                    command.symbol(),
                    snapshotOffset);
            if (ack != null) {
                ack.acknowledge();
            }
            return;
        }

        processCommand(command);

        this.lastProcessedOffset.set(offset);
        long count = processedCommands.incrementAndGet();

        // Trigger periodic snapshot
        if (count % snapshotInterval == 0) {
            triggerSnapshots(offset);
        }

        if (ack != null) {
            ack.acknowledge();
        }
    }

    public void processCommand(OrderCommand command) {
        MatchingEngine engine = getOrCreateEngine(command.symbol());

        if (command instanceof PlaceOrderCommand placeCmd) {
            long internalOrderId = engine.nextOrderSequence();
            long price =
                    (placeCmd.price() != null) ? FixedPoint.fromBigDecimal(placeCmd.price()) : 0L;
            long quantity = FixedPoint.fromBigDecimal(placeCmd.quantity());
            long stopPrice =
                    (placeCmd.stopPrice() != null)
                            ? FixedPoint.fromBigDecimal(placeCmd.stopPrice())
                            : 0L;
            long timestamp = placeCmd.timestamp().toEpochMilli();

            Order order;
            if (placeCmd.type() == OrderType.MARKET) {
                order =
                        Order.market(
                                internalOrderId,
                                placeCmd.orderId(),
                                placeCmd.userId(),
                                placeCmd.symbol(),
                                placeCmd.side(),
                                quantity,
                                timestamp);
            } else if (placeCmd.type() == OrderType.STOP_LIMIT) {
                order =
                        Order.stopLimit(
                                internalOrderId,
                                placeCmd.orderId(),
                                placeCmd.userId(),
                                placeCmd.symbol(),
                                placeCmd.side(),
                                price,
                                stopPrice,
                                quantity,
                                timestamp);
            } else {
                order =
                        new Order(
                                internalOrderId,
                                placeCmd.orderId(),
                                placeCmd.userId(),
                                placeCmd.symbol(),
                                placeCmd.side(),
                                placeCmd.type(),
                                placeCmd.timeInForce(),
                                price,
                                stopPrice,
                                quantity,
                                OrderStatus.NEW,
                                timestamp);
            }

            MatchResult result = engine.processOrder(order);

            if (this.state == EngineLifecycleState.ACTIVE) {
                publishEvents(placeCmd, result);
            }
        } else if (command instanceof CancelOrderCommand cancelCmd) {
            Order cancelled = engine.cancelOrder(cancelCmd.orderId());
            if (this.state == EngineLifecycleState.ACTIVE && cancelled != null) {
                publishCancelEvent(cancelCmd, cancelled);
            }
        }
    }

    private void publishEvents(PlaceOrderCommand command, MatchResult result) {
        if (kafkaTemplate == null) {
            return;
        }

        // 1. OrderAcceptedEvent for resting orders
        if (result.restedOnBook() || result.takerOrder().isStopLimit()) {
            UUID eventId =
                    UUID.nameUUIDFromBytes(
                            (command.symbol().value() + ":accepted:" + command.orderId())
                                    .getBytes(StandardCharsets.UTF_8));
            OrderAcceptedEvent acceptedEvent =
                    new OrderAcceptedEvent(
                            eventId,
                            command.timestamp(),
                            command.traceId(),
                            command.orderId(),
                            command.userId(),
                            command.clientOrderId(),
                            command.symbol(),
                            command.side(),
                            command.type(),
                            command.price(),
                            command.quantity(),
                            command.timeInForce() != null ? command.timeInForce() : TimeInForce.GTC,
                            command.stopPrice(),
                            result.takerOrder().getStatus());
            kafkaTemplate.send(
                    KafkaTopicConstants.ORDER_EVENTS, command.symbol().value(), acceptedEvent);
        }

        // 2. TradeExecutedEvents
        for (TradeExecutedEvent trade : result.trades()) {
            kafkaTemplate.send(KafkaTopicConstants.TRADES, command.symbol().value(), trade);
        }

        // 3. OrderTriggeredEvents
        for (OrderTriggeredEvent triggered : result.triggeredEvents()) {
            kafkaTemplate.send(
                    KafkaTopicConstants.ORDER_EVENTS, command.symbol().value(), triggered);
        }

        // 4. Cancelled makers from Self-Trade Prevention
        for (Order cancelledMaker : result.cancelledMakers()) {
            UUID eventId =
                    UUID.nameUUIDFromBytes(
                            (command.symbol().value()
                                            + ":stp-cancel:"
                                            + cancelledMaker.getExternalOrderId())
                                    .getBytes(StandardCharsets.UTF_8));
            BigDecimal priceBd = FixedPoint.toBigDecimal(cancelledMaker.getPrice());
            BigDecimal remainingQtyBd =
                    FixedPoint.toBigDecimal(cancelledMaker.getRemainingQuantity());
            BigDecimal quoteAmountBd =
                    (cancelledMaker.getSide() == OrderSide.BUY)
                            ? FixedPoint.toBigDecimal(
                                    FixedPoint.multiply(
                                            cancelledMaker.getPrice(),
                                            cancelledMaker.getRemainingQuantity()))
                            : null;
            OrderCancelledEvent cancelledEvent =
                    new OrderCancelledEvent(
                            eventId,
                            command.timestamp(),
                            command.traceId(),
                            cancelledMaker.getExternalOrderId(),
                            cancelledMaker.getUserId(),
                            command.symbol(),
                            cancelledMaker.getSide(),
                            priceBd,
                            remainingQtyBd,
                            quoteAmountBd,
                            CancellationReason.SELF_TRADE_PREVENTION);
            kafkaTemplate.send(
                    KafkaTopicConstants.ORDER_EVENTS, command.symbol().value(), cancelledEvent);
        }
    }

    private void publishCancelEvent(CancelOrderCommand command, Order cancelled) {
        if (kafkaTemplate == null) {
            return;
        }

        UUID eventId =
                UUID.nameUUIDFromBytes(
                        (command.symbol().value() + ":cancelled:" + command.orderId())
                                .getBytes(StandardCharsets.UTF_8));
        BigDecimal priceBd = FixedPoint.toBigDecimal(cancelled.getPrice());
        BigDecimal remainingQtyBd = FixedPoint.toBigDecimal(cancelled.getRemainingQuantity());
        BigDecimal quoteAmountBd =
                (cancelled.getSide() == OrderSide.BUY)
                        ? FixedPoint.toBigDecimal(
                                FixedPoint.multiply(
                                        cancelled.getPrice(), cancelled.getRemainingQuantity()))
                        : null;
        OrderCancelledEvent cancelledEvent =
                new OrderCancelledEvent(
                        eventId,
                        command.timestamp(),
                        command.traceId(),
                        cancelled.getExternalOrderId(),
                        cancelled.getUserId(),
                        command.symbol(),
                        cancelled.getSide(),
                        priceBd,
                        remainingQtyBd,
                        quoteAmountBd,
                        CancellationReason.USER_REQUESTED);
        kafkaTemplate.send(
                KafkaTopicConstants.ORDER_EVENTS, command.symbol().value(), cancelledEvent);
    }

    public void triggerSnapshots(long lastKafkaOffset) {
        for (MatchingEngine engine : engines.values()) {
            MatchingEngineSnapshot snapshot = engine.takeSnapshot(lastKafkaOffset);
            snapshotService.saveSnapshotAsync(snapshot);
            engineSnapshotOffsets.put(engine.getSymbol(), lastKafkaOffset);
        }
    }

    @PreDestroy
    public void onShutdown() {
        log.info("Shutdown detected. Persisting synchronous snapshots for all matching engines.");
        for (MatchingEngine engine : engines.values()) {
            MatchingEngineSnapshot snapshot = engine.takeSnapshot(lastProcessedOffset.get());
            snapshotService.saveSnapshot(snapshot);
        }
    }
}
