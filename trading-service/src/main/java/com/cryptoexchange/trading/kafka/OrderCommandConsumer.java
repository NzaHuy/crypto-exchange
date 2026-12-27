package com.cryptoexchange.trading.kafka;

import com.cryptoexchange.common.command.CancelOrderCommand;
import com.cryptoexchange.common.command.OrderCommand;
import com.cryptoexchange.common.command.PlaceOrderCommand;
import com.cryptoexchange.common.constant.KafkaTopicConstants;
import com.cryptoexchange.common.enums.CancellationReason;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.event.OrderAcceptedEvent;
import com.cryptoexchange.common.event.OrderCancelledEvent;
import com.cryptoexchange.common.event.OrderExpiredEvent;
import com.cryptoexchange.common.event.OrderRejectedEvent;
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
import com.cryptoexchange.trading.metrics.TradingMetrics;
import com.cryptoexchange.trading.orderbook.Order;
import com.cryptoexchange.trading.orderbook.OrderBook;
import com.cryptoexchange.trading.orderbook.StopOrderBook;
import com.cryptoexchange.trading.repository.TradingPairRepository;
import com.cryptoexchange.trading.snapshot.MatchingEngineSnapshot;
import com.cryptoexchange.trading.snapshot.SnapshotService;
import jakarta.annotation.PreDestroy;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.event.ListenerContainerIdleEvent;
import org.springframework.kafka.listener.ConsumerSeekAware;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

/**
 * Kafka consumer coordinator for incoming trading commands.
 *
 * <p>Enforces strict Price-Time Priority by processing order commands per symbol with one consumer
 * thread per partition. Manages recovery lifecycle (RECOVERY vs ACTIVE), seeks Kafka consumer
 * partitions to snapshotOffset + 1 on startup, suppresses outgoing domain events during replay,
 * deduplicates at-least-once command deliveries, awaits broker acknowledgments before committing
 * offsets, and triggers periodic snapshots.
 */
@Component
public class OrderCommandConsumer implements ConsumerSeekAware {

    private static final Logger log = LoggerFactory.getLogger(OrderCommandConsumer.class);
    private static final long SHUTDOWN_ASYNC_WAIT_SECONDS = 5L;

    private final SnapshotService snapshotService;
    private final EngineReadinessIndicator readinessIndicator;
    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final TradingPairRepository tradingPairRepository;
    private final ConsumerFactory<String, OrderCommand> consumerFactory;
    private final TradingMetrics tradingMetrics;
    private final long snapshotInterval;
    private final Duration sendTimeout;
    private final int dedupCacheSize;

    private final ConcurrentHashMap<Symbol, MatchingEngine> engines = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Symbol, Long> engineSnapshotOffsets = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Symbol, Integer> engineSnapshotPartitions =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Symbol, Long> engineLatestOffsets = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Symbol, Integer> enginePartitions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Integer, Long> partitionLatestOffsets =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Integer, AtomicLong> partitionCommandCounts =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<TopicPartition, Long> partitionWatermarks =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<TopicPartition, Boolean> partitionCaughtUp =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Integer, PendingPublish> pendingPublishByPartition =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Integer, Set<UUID>> partitionProcessedCommandIds =
            new ConcurrentHashMap<>();
    private final Set<CompletableFuture<Void>> inFlightSnapshots = ConcurrentHashMap.newKeySet();

    private volatile EngineLifecycleState state = EngineLifecycleState.RECOVERY;
    private final AtomicLong processedCommands = new AtomicLong(0L);
    private final AtomicLong lastProcessedOffset = new AtomicLong(-1L);
    private final AtomicLong highWatermark = new AtomicLong(-1L);

    public OrderCommandConsumer(
            SnapshotService snapshotService,
            EngineReadinessIndicator readinessIndicator,
            KafkaTemplate<String, Object> kafkaTemplate,
            TradingPairRepository tradingPairRepository,
            ConsumerFactory<String, OrderCommand> consumerFactory,
            TradingMetrics tradingMetrics,
            @Value("${trading.snapshot.interval-commands:10000}") long snapshotInterval,
            @Value("${trading.kafka.consumer.send-timeout:5s}") Duration sendTimeout,
            @Value("${trading.kafka.consumer.dedup-cache-size:10000}") int dedupCacheSize) {
        this.snapshotService =
                Objects.requireNonNull(snapshotService, "snapshotService must not be null");
        this.readinessIndicator =
                Objects.requireNonNull(readinessIndicator, "readinessIndicator must not be null");
        this.kafkaTemplate = kafkaTemplate;
        this.tradingPairRepository = tradingPairRepository;
        this.consumerFactory = consumerFactory;
        this.tradingMetrics =
                Objects.requireNonNull(tradingMetrics, "tradingMetrics must not be null");
        this.snapshotInterval = Math.max(1L, snapshotInterval);
        this.sendTimeout =
                (sendTimeout != null && !sendTimeout.isNegative() && !sendTimeout.isZero())
                        ? sendTimeout
                        : Duration.ofSeconds(5);
        this.dedupCacheSize = Math.max(1, dedupCacheSize);
    }

    public EngineLifecycleState getState() {
        return state;
    }

    public void setState(EngineLifecycleState state) {
        this.state = Objects.requireNonNull(state, "state must not be null");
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
                            new MatchingEngine(
                                    s,
                                    orderBook,
                                    stopOrderBook,
                                    0L,
                                    0L,
                                    0L,
                                    MatchingEngine.DEFAULT_SLIPPAGE_BPS,
                                    MatchingEngine.DEFAULT_MAX_TRIGGER_CASCADE);
                    Optional<MatchingEngineSnapshot> snapshotOpt = snapshotService.loadSnapshot(s);
                    if (snapshotOpt.isPresent()) {
                        MatchingEngineSnapshot snapshot = snapshotOpt.get();
                        engine.restoreFromSnapshot(snapshot);
                        engineSnapshotOffsets.put(s, snapshot.lastKafkaOffset());
                        engineSnapshotPartitions.put(s, snapshot.kafkaPartition());
                        engineLatestOffsets.put(s, snapshot.lastKafkaOffset());
                        enginePartitions.put(s, snapshot.kafkaPartition());
                        partitionLatestOffsets.merge(
                                snapshot.kafkaPartition(), snapshot.lastKafkaOffset(), Math::max);
                        log.info(
                                "Restored engine for {} from snapshot at partition {} offset {}",
                                s,
                                snapshot.kafkaPartition(),
                                snapshot.lastKafkaOffset());
                        publishOrderBookMetrics(s, engine);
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
        for (TopicPartition tp : assignments.keySet()) {
            this.partitionWatermarks.remove(tp);
            this.partitionCaughtUp.remove(tp);
        }
        this.highWatermark.set(-1L);

        // Reset any existing in-memory engine state for the newly assigned partitions so a live
        // consumer rebalance cannot double-apply replayed commands onto ahead-of-snapshot books.
        awaitInFlightSnapshots();
        Set<Integer> assignedPartitionIds =
                assignments.keySet().stream()
                        .map(TopicPartition::partition)
                        .collect(Collectors.toSet());
        Set<Symbol> resetSymbols = resetStateForPartitions(assignedPartitionIds);

        // Preload any persisted snapshots on disk first so snapshot offsets are known even if DB
        // is unavailable or does not yet contain all symbols.
        Map<Symbol, MatchingEngineSnapshot> diskSnapshots = snapshotService.loadAllSnapshots();
        for (Symbol symbol : diskSnapshots.keySet()) {
            getOrCreateEngine(symbol);
        }
        for (Symbol symbol : resetSymbols) {
            getOrCreateEngine(symbol);
        }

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

        boolean anyCorruptedSnapshot = snapshotService.hasAnyCorruptedSnapshot();
        Map<TopicPartition, Long> partitionResumeOffsets = new HashMap<>();
        for (TopicPartition partition : assignments.keySet()) {
            long minResumeOffset = Long.MAX_VALUE;
            boolean anySnapshotFound = false;
            if (!anyCorruptedSnapshot) {
                for (Map.Entry<Symbol, Long> entry : engineSnapshotOffsets.entrySet()) {
                    Long snapshotOffset = entry.getValue();
                    int snapshotPartition =
                            engineSnapshotPartitions.getOrDefault(entry.getKey(), 0);
                    if (snapshotOffset != null
                            && snapshotOffset >= 0L
                            && snapshotPartition == partition.partition()) {
                        anySnapshotFound = true;
                        minResumeOffset = Math.min(minResumeOffset, snapshotOffset + 1L);
                    }
                }
            }
            if (anySnapshotFound) {
                log.info("Seeking partition {} to resume offset {}", partition, minResumeOffset);
                callback.seek(partition.topic(), partition.partition(), minResumeOffset);
                partitionResumeOffsets.put(partition, minResumeOffset);
            } else {
                log.info(
                        "No valid snapshots for full recovery. Seeking partition {} to beginning",
                        partition);
                callback.seekToBeginning(partition.topic(), partition.partition());
            }
        }

        initializeWatermarksOnAssignment(assignments.keySet(), partitionResumeOffsets);
    }

    @Override
    public void onPartitionsRevoked(Collection<TopicPartition> partitions) {
        if (partitions == null || partitions.isEmpty()) {
            return;
        }
        log.info("Partitions revoked: {}", partitions);
        awaitInFlightSnapshots();
        for (TopicPartition tp : partitions) {
            partitionWatermarks.remove(tp);
            partitionCaughtUp.remove(tp);
        }
        Set<Integer> revokedPartitionIds =
                partitions.stream().map(TopicPartition::partition).collect(Collectors.toSet());
        resetStateForPartitions(revokedPartitionIds);
    }

    private Set<Symbol> resetStateForPartitions(Set<Integer> partitionIds) {
        Set<Symbol> resetSymbols = new HashSet<>();
        if (partitionIds.isEmpty()) {
            return resetSymbols;
        }
        for (Integer partitionId : partitionIds) {
            partitionLatestOffsets.remove(partitionId);
            partitionCommandCounts.remove(partitionId);
            pendingPublishByPartition.remove(partitionId);
            partitionProcessedCommandIds.remove(partitionId);
        }
        for (Symbol symbol : List.copyOf(engines.keySet())) {
            Integer ownerPartition =
                    enginePartitions.getOrDefault(symbol, engineSnapshotPartitions.get(symbol));
            if (ownerPartition != null && partitionIds.contains(ownerPartition)) {
                engines.remove(symbol);
                tradingMetrics.removeOrderBookMetrics(symbol);
                engineSnapshotOffsets.remove(symbol);
                engineSnapshotPartitions.remove(symbol);
                engineLatestOffsets.remove(symbol);
                enginePartitions.remove(symbol);
                resetSymbols.add(symbol);
            }
        }
        return resetSymbols;
    }

    private void initializeWatermarksOnAssignment(
            Set<TopicPartition> partitions, Map<TopicPartition, Long> partitionResumeOffsets) {
        if (consumerFactory == null || partitions.isEmpty()) {
            return;
        }
        try (Consumer<String, OrderCommand> metaConsumer = consumerFactory.createConsumer()) {
            Map<TopicPartition, Long> endOffsets = metaConsumer.endOffsets(partitions);
            Map<TopicPartition, Long> beginningOffsets =
                    partitionResumeOffsets.size() == partitions.size()
                            ? Map.of()
                            : metaConsumer.beginningOffsets(partitions);

            long maxEnd = -1L;
            for (TopicPartition tp : partitions) {
                long endOffset = endOffsets.getOrDefault(tp, 0L);
                long startOffset =
                        partitionResumeOffsets.containsKey(tp)
                                ? partitionResumeOffsets.get(tp)
                                : beginningOffsets.getOrDefault(tp, 0L);
                maxEnd = Math.max(maxEnd, endOffset);
                partitionWatermarks.put(tp, endOffset);
                partitionCaughtUp.put(tp, endOffset <= startOffset);
            }
            if (maxEnd >= 0L) {
                highWatermark.set(maxEnd);
                log.info("Initialized recovery high watermark to offset {}", maxEnd);
            }
            if (allAssignedPartitionsCaughtUp()) {
                transitionToActive("ACTIVE: Engine caught up at assignment (no pending replay)");
            }
        } catch (Exception e) {
            log.warn(
                    "Could not query initial Kafka endOffsets during assignment: {}",
                    e.getMessage());
        }
    }

    @KafkaListener(
            topics = KafkaTopicConstants.ORDER_COMMANDS,
            groupId = "${spring.kafka.consumer.group-id:matching-engine}",
            containerFactory = "orderCommandKafkaListenerContainerFactory",
            autoStartup = "${trading.kafka.consumer.auto-startup:true}")
    public void onMessage(
            ConsumerRecord<String, OrderCommand> record,
            Acknowledgment ack,
            Consumer<?, ?> consumer) {
        TopicPartition partition = new TopicPartition(record.topic(), record.partition());
        long offset = record.offset();

        initializeFallbackWatermarkIfNeeded(partition, consumer);

        OrderCommand command = record.value();
        if (command == null) {
            log.warn("Received null OrderCommand at offset {}", offset);
            acknowledge(ack);
            maybeTransitionToActive(partition, offset);
            return;
        }

        // Skip if this message was already included in a prior snapshot on the same partition
        Long snapshotOffset = engineSnapshotOffsets.get(command.symbol());
        Integer snapshotPartition = engineSnapshotPartitions.get(command.symbol());
        if (snapshotOffset != null
                && (snapshotPartition == null || snapshotPartition == record.partition())
                && offset <= snapshotOffset) {
            log.debug(
                    "Skipping message at offset {} for {} (already in snapshot at offset {})",
                    offset,
                    command.symbol(),
                    snapshotOffset);
            this.lastProcessedOffset.set(offset);
            acknowledge(ack);
            maybeTransitionToActive(partition, offset);
            return;
        }

        // If this record is strictly past the recovery watermark, transition to ACTIVE before
        // processing so its live domain events are not suppressed.
        maybeTransitionToActiveOnLiveOffset(partition, offset);

        boolean publishEvents = isPartitionActive(partition);

        PendingPublish pending = pendingPublishByPartition.get(record.partition());
        if (pending != null && pending.offset == offset) {
            // Retry of a previously executed command whose output publish failed: do NOT re-run
            // MatchingEngine (in-memory book is already mutated), only finish publishing events.
            publishPendingEvents(pending);
            pendingPublishByPartition.remove(record.partition());
        } else {
            if (isDuplicateCommand(record.partition(), command)) {
                log.info(
                        "Skipping duplicate command {} (orderId={}) at partition {} offset {}",
                        command.commandId(),
                        command.orderId(),
                        record.partition(),
                        offset);
                recordProcessedCommandId(record.partition(), command.commandId());
                this.lastProcessedOffset.set(offset);
                acknowledge(ack);
                maybeTransitionToActive(partition, offset);
                return;
            }

            // Process while still in RECOVERY if this partition is still replaying; transition to
            // ACTIVE happens strictly AFTER processing so replayed commands never emit duplicate
            // events.
            List<OutboundEvent> outboundEvents = executeCommand(command, publishEvents);
            if (publishEvents && kafkaTemplate != null && !outboundEvents.isEmpty()) {
                PendingPublish newPending = new PendingPublish(offset, outboundEvents);
                pendingPublishByPartition.put(record.partition(), newPending);
                publishPendingEvents(newPending);
                pendingPublishByPartition.remove(record.partition());
            }
        }

        recordProcessedCommandId(record.partition(), command.commandId());
        this.enginePartitions.put(command.symbol(), record.partition());
        this.engineLatestOffsets.put(command.symbol(), offset);
        this.partitionLatestOffsets.put(record.partition(), offset);
        this.lastProcessedOffset.set(offset);
        processedCommands.incrementAndGet();
        long partitionCount =
                partitionCommandCounts
                        .computeIfAbsent(record.partition(), ignored -> new AtomicLong(0L))
                        .incrementAndGet();

        if (partitionCount % snapshotInterval == 0) {
            triggerPartitionSnapshots(record.partition(), offset);
        }

        acknowledge(ack);
        maybeTransitionToActive(partition, offset);
    }

    @EventListener
    public void onContainerIdle(ListenerContainerIdleEvent event) {
        if (this.state != EngineLifecycleState.RECOVERY) {
            return;
        }
        Consumer<?, ?> consumer = event.getConsumer();
        Collection<TopicPartition> partitions = event.getTopicPartitions();
        if (consumer == null || partitions == null || partitions.isEmpty()) {
            return;
        }
        try {
            Map<TopicPartition, Long> endOffsets = consumer.endOffsets(partitions);
            for (TopicPartition tp : partitions) {
                long endOffset = endOffsets.getOrDefault(tp, 0L);
                long position = consumer.position(tp);
                partitionWatermarks.putIfAbsent(tp, endOffset);
                boolean partitionDone = position >= endOffset;
                partitionCaughtUp.put(tp, partitionDone);
            }
            if (allAssignedPartitionsCaughtUp()) {
                transitionToActive("ACTIVE: Engine caught up on idle container");
            }
        } catch (Exception e) {
            log.warn("Could not evaluate recovery catch-up on idle event: {}", e.getMessage());
        }
    }

    private void initializeFallbackWatermarkIfNeeded(
            TopicPartition partition, Consumer<?, ?> consumer) {
        if (this.state != EngineLifecycleState.RECOVERY
                || partitionWatermarks.containsKey(partition)) {
            return;
        }
        if (highWatermark.get() >= 0L) {
            partitionWatermarks.put(partition, highWatermark.get());
            partitionCaughtUp.putIfAbsent(partition, false);
            return;
        }
        if (consumer != null) {
            try {
                Set<TopicPartition> assignment = consumer.assignment();
                Map<TopicPartition, Long> endOffsets = consumer.endOffsets(assignment);
                long maxEnd = 0L;
                for (Map.Entry<TopicPartition, Long> entry : endOffsets.entrySet()) {
                    partitionWatermarks.putIfAbsent(entry.getKey(), entry.getValue());
                    partitionCaughtUp.putIfAbsent(entry.getKey(), false);
                    maxEnd = Math.max(maxEnd, entry.getValue());
                }
                highWatermark.set(maxEnd);
                log.info("Initialized Kafka high watermark to offset {}", maxEnd);
            } catch (Exception e) {
                log.warn("Could not query consumer endOffsets: {}", e.getMessage());
            }
        }
    }

    private void maybeTransitionToActiveOnLiveOffset(TopicPartition partition, long offset) {
        if (this.state != EngineLifecycleState.RECOVERY) {
            return;
        }
        Long watermark = partitionWatermarks.get(partition);
        long effectiveWatermark = (watermark != null) ? watermark : highWatermark.get();
        if (effectiveWatermark >= 0L && offset >= effectiveWatermark) {
            if (watermark == null) {
                transitionToActive("ACTIVE: Engine caught up before live offset " + offset);
            } else {
                markPartitionCaughtUp(
                        partition, "ACTIVE: Engine caught up before live offset " + offset);
            }
        }
    }

    private void maybeTransitionToActive(TopicPartition partition, long processedOffset) {
        if (this.state != EngineLifecycleState.RECOVERY) {
            return;
        }
        Long watermark = partitionWatermarks.get(partition);
        if (watermark == null) {
            long globalWatermark = highWatermark.get();
            if (globalWatermark >= 0L && processedOffset >= globalWatermark - 1L) {
                transitionToActive("ACTIVE: Engine ready at offset " + processedOffset);
            }
            return;
        }
        if (processedOffset >= watermark - 1L) {
            markPartitionCaughtUp(partition, "ACTIVE: Engine ready at offset " + processedOffset);
        }
    }

    private void markPartitionCaughtUp(TopicPartition partition, String activeMessage) {
        partitionCaughtUp.put(partition, true);
        if (allAssignedPartitionsCaughtUp()) {
            transitionToActive(activeMessage);
        }
    }

    private boolean isPartitionActive(TopicPartition partition) {
        return this.state == EngineLifecycleState.ACTIVE
                || Boolean.TRUE.equals(partitionCaughtUp.get(partition));
    }

    private boolean allAssignedPartitionsCaughtUp() {
        return !partitionCaughtUp.isEmpty()
                && partitionCaughtUp.values().stream().allMatch(Boolean::booleanValue);
    }

    private void transitionToActive(String message) {
        this.state = EngineLifecycleState.ACTIVE;
        this.readinessIndicator.setReady(true, message);
        log.info("Matching engine transitioned from RECOVERY to ACTIVE ({})", message);
    }

    private static void acknowledge(Acknowledgment ack) {
        if (ack != null) {
            ack.acknowledge();
        }
    }

    private boolean isDuplicateCommand(int partition, OrderCommand command) {
        Set<UUID> seen = partitionProcessedCommandIds.get(partition);
        if (seen != null && command.commandId() != null && seen.contains(command.commandId())) {
            return true;
        }
        if (command instanceof PlaceOrderCommand placeCmd) {
            MatchingEngine engine = engines.get(placeCmd.symbol());
            return engine != null && engine.containsOrder(placeCmd.orderId());
        }
        return false;
    }

    private void recordProcessedCommandId(int partition, UUID commandId) {
        if (commandId == null) {
            return;
        }
        Set<UUID> seen =
                partitionProcessedCommandIds.computeIfAbsent(
                        partition, ignored -> createBoundedDedupSet(dedupCacheSize));
        seen.add(commandId);
    }

    private static Set<UUID> createBoundedDedupSet(int maxSize) {
        return Collections.newSetFromMap(
                new LinkedHashMap<>(Math.min(maxSize, 1024), 0.75f, true) {
                    @Override
                    protected boolean removeEldestEntry(Map.Entry<UUID, Boolean> eldest) {
                        return size() > maxSize;
                    }
                });
    }

    public void processCommand(OrderCommand command) {
        processCommand(command, this.state == EngineLifecycleState.ACTIVE);
    }

    public void processCommand(OrderCommand command, boolean publishEvents) {
        List<OutboundEvent> outboundEvents = executeCommand(command, publishEvents);
        if (publishEvents && kafkaTemplate != null && !outboundEvents.isEmpty()) {
            publishPendingEvents(new PendingPublish(-1L, outboundEvents));
        }
    }

    private List<OutboundEvent> executeCommand(OrderCommand command, boolean buildEvents) {
        MatchingEngine engine = getOrCreateEngine(command.symbol());

        if (command instanceof PlaceOrderCommand placeCmd) {
            long internalOrderId = engine.nextOrderSequence();
            Order order = toOrder(placeCmd, internalOrderId);
            long startNanos = buildEvents ? System.nanoTime() : 0L;
            MatchResult result;
            try {
                result = engine.processOrder(order, placeCmd.traceId());
            } catch (RuntimeException ex) {
                if (ex instanceof IllegalArgumentException
                        && placeCmd.type() == OrderType.STOP_LIMIT) {
                    if (buildEvents) {
                        tradingMetrics.recordMatchingDuration(
                                placeCmd.symbol(),
                                OrderStatus.REJECTED.name(),
                                System.nanoTime() - startNanos);
                    }
                    log.info(
                            "Rejecting STOP_LIMIT order {} on {}: {}",
                            placeCmd.orderId(),
                            placeCmd.symbol(),
                            ex.getMessage());
                    if (!buildEvents) {
                        return List.of();
                    }
                    return List.of(
                            buildOrderRejectedEvent(
                                    placeCmd, placeCmd.quantity(), ex.getMessage()));
                }
                if (buildEvents) {
                    tradingMetrics.recordMatchingDuration(
                            placeCmd.symbol(),
                            TradingMetrics.RESULT_ERROR,
                            System.nanoTime() - startNanos);
                }
                throw ex;
            }

            long elapsedNanos = buildEvents ? (System.nanoTime() - startNanos) : 0L;
            publishOrderBookMetrics(placeCmd.symbol(), engine);

            if (!buildEvents) {
                return List.of();
            }
            tradingMetrics.recordMatchingDuration(
                    placeCmd.symbol(), result.takerOrder().getStatus().name(), elapsedNanos);
            tradingMetrics.recordTrades(result.trades());
            return buildPlaceOrderEvents(placeCmd, result);
        }

        if (command instanceof CancelOrderCommand cancelCmd) {
            Order existing = engine.findOrder(cancelCmd.orderId());
            if (existing == null) {
                log.info(
                        "Ignoring cancel for order {} on {}: order not found in active or stop book",
                        cancelCmd.orderId(),
                        cancelCmd.symbol());
                return List.of();
            }
            if (!existing.getUserId().equals(cancelCmd.userId())) {
                log.warn(
                        "Ignoring cancel for order {} on {}: user {} does not own order",
                        cancelCmd.orderId(),
                        cancelCmd.symbol(),
                        cancelCmd.userId());
                return List.of();
            }
            Order cancelled = engine.cancelOrder(cancelCmd.orderId());
            if (cancelled != null) {
                publishOrderBookMetrics(cancelCmd.symbol(), engine);
            }
            if (!buildEvents || cancelled == null) {
                return List.of();
            }
            return List.of(
                    buildOrderCancelledEvent(
                            cancelCmd.symbol(),
                            cancelCmd.timestamp(),
                            cancelCmd.traceId(),
                            cancelled,
                            "cancelled",
                            CancellationReason.USER_REQUESTED));
        }

        return List.of();
    }

    private void publishOrderBookMetrics(Symbol symbol, MatchingEngine engine) {
        tradingMetrics.updateOrderBookMetrics(
                symbol,
                engine.getBidLevelsCount(),
                engine.getAskLevelsCount(),
                engine.getBestBid(),
                engine.getBestAsk());
    }

    private static Order toOrder(PlaceOrderCommand placeCmd, long internalOrderId) {
        long price = (placeCmd.price() != null) ? FixedPoint.fromBigDecimal(placeCmd.price()) : 0L;
        long quantity = FixedPoint.fromBigDecimal(placeCmd.quantity());
        long stopPrice =
                (placeCmd.stopPrice() != null)
                        ? FixedPoint.fromBigDecimal(placeCmd.stopPrice())
                        : 0L;
        long timestamp = placeCmd.timestamp().toEpochMilli();

        if (placeCmd.type() == OrderType.MARKET) {
            long executionPriceBound =
                    (placeCmd.executionPriceBound() != null)
                            ? FixedPoint.fromBigDecimal(placeCmd.executionPriceBound())
                            : 0L;
            return Order.market(
                    internalOrderId,
                    placeCmd.orderId(),
                    placeCmd.userId(),
                    placeCmd.symbol(),
                    placeCmd.side(),
                    quantity,
                    timestamp,
                    executionPriceBound);
        }
        if (placeCmd.type() == OrderType.STOP_LIMIT) {
            return Order.stopLimit(
                    internalOrderId,
                    placeCmd.orderId(),
                    placeCmd.userId(),
                    placeCmd.symbol(),
                    placeCmd.side(),
                    price,
                    stopPrice,
                    quantity,
                    placeCmd.timeInForce(),
                    timestamp);
        }
        return new Order(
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

    private List<OutboundEvent> buildPlaceOrderEvents(
            PlaceOrderCommand command, MatchResult result) {
        List<OutboundEvent> events = new ArrayList<>();
        String key = command.symbol().value();
        Order taker = result.takerOrder();

        // 1. OrderAcceptedEvent only for resting limit orders or untriggered stop-limit orders
        if (result.restedOnBook()
                || (taker.isStopLimit() && taker.getStatus() == OrderStatus.UNTRIGGERED)) {
            UUID eventId =
                    deterministicEventId(
                            command.symbol(), "accepted", command.orderId().toString());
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
                            taker.getStatus());
            events.add(new OutboundEvent(KafkaTopicConstants.ORDER_EVENTS, key, acceptedEvent));
        }

        // 2. TradeExecutedEvents
        for (TradeExecutedEvent trade : result.trades()) {
            events.add(new OutboundEvent(KafkaTopicConstants.TRADES, key, trade));
        }

        // 3. OrderTriggeredEvents
        for (OrderTriggeredEvent triggered : result.triggeredEvents()) {
            events.add(new OutboundEvent(KafkaTopicConstants.ORDER_EVENTS, key, triggered));
        }

        // 4. Cancelled makers from Self-Trade Prevention
        for (Order cancelledMaker : result.cancelledMakers()) {
            events.add(
                    buildOrderCancelledEvent(
                            command.symbol(),
                            command.timestamp(),
                            command.traceId(),
                            cancelledMaker,
                            "stp-cancel",
                            CancellationReason.SELF_TRADE_PREVENTION));
        }

        // 5. Terminal taker outcomes: EXPIRED (IOC / partial MARKET) or REJECTED (FOK / MARKET)
        if (taker.getStatus() == OrderStatus.EXPIRED) {
            events.add(buildOrderExpiredEvent(command, taker));
        } else if (taker.getStatus() == OrderStatus.REJECTED) {
            BigDecimal remainingQty = FixedPoint.toBigDecimal(taker.getRemainingQuantity());
            String reason =
                    (command.type() == OrderType.MARKET)
                            ? "Market order rejected: no opposing liquidity within slippage collar"
                            : "FOK order rejected: insufficient opposing liquidity";
            events.add(buildOrderRejectedEvent(command, remainingQty, reason));
        }

        // 6. Terminal outcomes for triggered STOP_LIMIT orders (e.g. IOC/FOK after trigger)
        for (Order triggered : result.terminatedTriggeredOrders()) {
            Instant triggerTimestamp =
                    (triggered.getTriggerTimestamp() != null)
                            ? triggered.getTriggerTimestamp()
                            : command.timestamp();
            if (triggered.getStatus() == OrderStatus.EXPIRED) {
                events.add(
                        buildTriggeredOrderExpiredEvent(
                                command.symbol(), triggerTimestamp, command.traceId(), triggered));
            } else if (triggered.getStatus() == OrderStatus.REJECTED) {
                events.add(
                        buildTriggeredOrderRejectedEvent(
                                command.symbol(),
                                triggerTimestamp,
                                command.traceId(),
                                triggered,
                                "FOK order rejected: insufficient opposing liquidity"));
            }
        }

        return events;
    }

    private OutboundEvent buildOrderExpiredEvent(PlaceOrderCommand command, Order taker) {
        UUID eventId =
                deterministicEventId(command.symbol(), "expired", command.orderId().toString());
        BigDecimal remainingQty = FixedPoint.toBigDecimal(taker.getRemainingQuantity());
        BigDecimal quoteAmount =
                computeBuyQuoteAmount(command.side(), command.price(), remainingQty);
        OrderExpiredEvent expiredEvent =
                new OrderExpiredEvent(
                        eventId,
                        command.timestamp(),
                        command.traceId(),
                        command.orderId(),
                        command.userId(),
                        command.symbol(),
                        command.side(),
                        command.price(),
                        remainingQty,
                        quoteAmount,
                        FixedPoint.toBigDecimal(taker.getFilledQuantity()));
        return new OutboundEvent(
                KafkaTopicConstants.ORDER_EVENTS, command.symbol().value(), expiredEvent);
    }

    private OutboundEvent buildOrderRejectedEvent(
            PlaceOrderCommand command, BigDecimal remainingQty, String reasonMessage) {
        UUID eventId =
                deterministicEventId(command.symbol(), "rejected", command.orderId().toString());
        BigDecimal quoteAmount =
                computeBuyQuoteAmount(command.side(), command.price(), remainingQty);
        OrderRejectedEvent rejectedEvent =
                new OrderRejectedEvent(
                        eventId,
                        command.timestamp(),
                        command.traceId(),
                        command.orderId(),
                        command.userId(),
                        command.symbol(),
                        command.side(),
                        command.price(),
                        remainingQty,
                        quoteAmount,
                        ErrorCode.INVALID_INPUT,
                        reasonMessage);
        return new OutboundEvent(
                KafkaTopicConstants.ORDER_EVENTS, command.symbol().value(), rejectedEvent);
    }

    private OutboundEvent buildTriggeredOrderExpiredEvent(
            Symbol symbol, Instant timestamp, String traceId, Order triggered) {
        TriggeredTerminationFields fields =
                triggeredTerminationFields(symbol, "expired", triggered);
        OrderExpiredEvent expiredEvent =
                new OrderExpiredEvent(
                        fields.eventId(),
                        timestamp,
                        traceId,
                        triggered.getExternalOrderId(),
                        triggered.getUserId(),
                        symbol,
                        triggered.getSide(),
                        fields.price(),
                        fields.remainingQuantity(),
                        fields.quoteAmount(),
                        FixedPoint.toBigDecimal(triggered.getFilledQuantity()));
        return new OutboundEvent(KafkaTopicConstants.ORDER_EVENTS, symbol.value(), expiredEvent);
    }

    private OutboundEvent buildTriggeredOrderRejectedEvent(
            Symbol symbol,
            Instant timestamp,
            String traceId,
            Order triggered,
            String reasonMessage) {
        TriggeredTerminationFields fields =
                triggeredTerminationFields(symbol, "rejected", triggered);
        OrderRejectedEvent rejectedEvent =
                new OrderRejectedEvent(
                        fields.eventId(),
                        timestamp,
                        traceId,
                        triggered.getExternalOrderId(),
                        triggered.getUserId(),
                        symbol,
                        triggered.getSide(),
                        fields.price(),
                        fields.remainingQuantity(),
                        fields.quoteAmount(),
                        ErrorCode.INVALID_INPUT,
                        reasonMessage);
        return new OutboundEvent(KafkaTopicConstants.ORDER_EVENTS, symbol.value(), rejectedEvent);
    }

    private static TriggeredTerminationFields triggeredTerminationFields(
            Symbol symbol, String eventType, Order triggered) {
        UUID eventId =
                deterministicEventId(symbol, eventType, triggered.getExternalOrderId().toString());
        BigDecimal price = FixedPoint.toBigDecimal(triggered.getPrice());
        BigDecimal remainingQuantity = FixedPoint.toBigDecimal(triggered.getRemainingQuantity());
        BigDecimal quoteAmount =
                computeBuyQuoteAmount(triggered.getSide(), price, remainingQuantity);
        return new TriggeredTerminationFields(eventId, price, remainingQuantity, quoteAmount);
    }

    private record TriggeredTerminationFields(
            UUID eventId, BigDecimal price, BigDecimal remainingQuantity, BigDecimal quoteAmount) {}

    private OutboundEvent buildOrderCancelledEvent(
            Symbol symbol,
            Instant timestamp,
            String traceId,
            Order cancelled,
            String eventType,
            CancellationReason reason) {
        UUID eventId =
                deterministicEventId(symbol, eventType, cancelled.getExternalOrderId().toString());
        BigDecimal priceBd = FixedPoint.toBigDecimal(cancelled.getPrice());
        BigDecimal remainingQtyBd = FixedPoint.toBigDecimal(cancelled.getRemainingQuantity());
        BigDecimal quoteAmountBd =
                computeBuyQuoteAmount(cancelled.getSide(), priceBd, remainingQtyBd);
        OrderCancelledEvent cancelledEvent =
                new OrderCancelledEvent(
                        eventId,
                        timestamp,
                        traceId,
                        cancelled.getExternalOrderId(),
                        cancelled.getUserId(),
                        symbol,
                        cancelled.getSide(),
                        priceBd,
                        remainingQtyBd,
                        quoteAmountBd,
                        reason,
                        FixedPoint.toBigDecimal(cancelled.getFilledQuantity()));
        return new OutboundEvent(KafkaTopicConstants.ORDER_EVENTS, symbol.value(), cancelledEvent);
    }

    private static BigDecimal computeBuyQuoteAmount(
            OrderSide side, BigDecimal price, BigDecimal remainingQty) {
        if (side != OrderSide.BUY || price == null || remainingQty == null) {
            return null;
        }
        return FixedPoint.toBigDecimal(
                FixedPoint.multiply(
                        FixedPoint.fromBigDecimal(price), FixedPoint.fromBigDecimal(remainingQty)));
    }

    private void publishPendingEvents(PendingPublish pending) {
        while (pending.nextIndex < pending.events.size()) {
            OutboundEvent event = pending.events.get(pending.nextIndex);
            try {
                CompletableFuture<?> future =
                        kafkaTemplate.send(event.topic(), event.key(), event.payload());
                if (future != null) {
                    future.get(sendTimeout.toMillis(), TimeUnit.MILLISECONDS);
                }
                pending.nextIndex++;
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(
                        "Interrupted while publishing output event to "
                                + event.topic()
                                + " at offset "
                                + pending.offset,
                        ex);
            } catch (ExecutionException | TimeoutException ex) {
                throw new IllegalStateException(
                        "Failed to publish output event to "
                                + event.topic()
                                + " at offset "
                                + pending.offset,
                        ex);
            }
        }
    }

    private static UUID deterministicEventId(Symbol symbol, String eventType, String entityId) {
        return UUID.nameUUIDFromBytes(
                (symbol.value() + ":" + eventType + ":" + entityId)
                        .getBytes(StandardCharsets.UTF_8));
    }

    private void triggerPartitionSnapshots(int partition, long lastKafkaOffset) {
        for (MatchingEngine engine : engines.values()) {
            Integer enginePartition = enginePartitions.get(engine.getSymbol());
            if (enginePartition != null && enginePartition == partition) {
                long existingSnapshotOffset =
                        engineSnapshotOffsets.getOrDefault(engine.getSymbol(), -1L);
                if (existingSnapshotOffset >= lastKafkaOffset) {
                    continue;
                }
                saveEngineSnapshotAsync(engine, partition, lastKafkaOffset);
            }
        }
    }

    private void saveEngineSnapshotAsync(
            MatchingEngine engine, int partition, long lastKafkaOffset) {
        MatchingEngineSnapshot snapshot = engine.takeSnapshot(partition, lastKafkaOffset);
        CompletableFuture<Void> future = snapshotService.saveSnapshotAsync(snapshot);
        if (future != null) {
            inFlightSnapshots.add(future);
            future.whenComplete(
                    (ignored, ex) -> {
                        inFlightSnapshots.remove(future);
                        if (ex == null) {
                            engineSnapshotOffsets.put(engine.getSymbol(), lastKafkaOffset);
                            engineSnapshotPartitions.put(engine.getSymbol(), partition);
                        } else {
                            log.error(
                                    "Async snapshot persistence failed for {}",
                                    engine.getSymbol(),
                                    ex);
                        }
                    });
        }
    }

    @PreDestroy
    public void onShutdown() {
        log.info("Shutdown detected. Awaiting async snapshots and persisting latest state.");
        awaitInFlightSnapshots();
        for (MatchingEngine engine : engines.values()) {
            long offsetToSave = engineLatestOffsets.getOrDefault(engine.getSymbol(), -1L);
            if (offsetToSave < 0L) {
                continue;
            }
            int partition = enginePartitions.getOrDefault(engine.getSymbol(), 0);
            long partitionOffset = partitionLatestOffsets.getOrDefault(partition, offsetToSave);
            long effectiveOffset = Math.max(offsetToSave, partitionOffset);
            MatchingEngineSnapshot snapshot = engine.takeSnapshot(partition, effectiveOffset);
            snapshotService.saveSnapshot(snapshot);
            engineSnapshotOffsets.put(engine.getSymbol(), effectiveOffset);
            engineSnapshotPartitions.put(engine.getSymbol(), partition);
        }
    }

    private void awaitInFlightSnapshots() {
        CompletableFuture<?>[] pending = inFlightSnapshots.toArray(CompletableFuture[]::new);
        if (pending.length == 0) {
            return;
        }
        try {
            CompletableFuture.allOf(pending).get(SHUTDOWN_ASYNC_WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (Exception e) {
            log.warn("Timed out or interrupted awaiting async snapshots: {}", e.getMessage());
        }
    }

    private record OutboundEvent(String topic, String key, Object payload) {}

    private static final class PendingPublish {
        private final long offset;
        private final List<OutboundEvent> events;
        private int nextIndex;

        private PendingPublish(long offset, List<OutboundEvent> events) {
            this.offset = offset;
            this.events = events;
            this.nextIndex = 0;
        }
    }
}
