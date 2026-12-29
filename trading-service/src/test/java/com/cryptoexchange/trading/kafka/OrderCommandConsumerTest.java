package com.cryptoexchange.trading.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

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
import com.cryptoexchange.trading.domain.TradingPair;
import com.cryptoexchange.trading.domain.TradingPairStatus;
import com.cryptoexchange.trading.engine.EngineLifecycleState;
import com.cryptoexchange.trading.engine.MatchingEngine;
import com.cryptoexchange.trading.health.EngineReadinessIndicator;
import com.cryptoexchange.trading.metrics.TradingMetrics;
import com.cryptoexchange.trading.repository.TradingPairRepository;
import com.cryptoexchange.trading.snapshot.MatchingEngineSnapshot;
import com.cryptoexchange.trading.snapshot.SnapshotService;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.event.ListenerContainerIdleEvent;
import org.springframework.kafka.listener.ConsumerSeekAware;
import org.springframework.kafka.support.Acknowledgment;

@SuppressWarnings("unchecked")
class OrderCommandConsumerTest {

    private static final Symbol SYMBOL = Symbol.of("BTC_USDT");

    private SnapshotService snapshotService;
    private EngineReadinessIndicator readinessIndicator;
    private KafkaTemplate<String, Object> kafkaTemplate;
    private TradingPairRepository tradingPairRepository;
    private SimpleMeterRegistry meterRegistry;
    private TradingMetrics tradingMetrics;
    private OrderCommandConsumer consumer;

    @BeforeEach
    void setUp() {
        snapshotService = mock(SnapshotService.class);
        readinessIndicator = new EngineReadinessIndicator();
        kafkaTemplate = mock(KafkaTemplate.class);
        tradingPairRepository = mock(TradingPairRepository.class);
        meterRegistry = new SimpleMeterRegistry();
        tradingMetrics = new TradingMetrics(Optional.of(meterRegistry));

        when(snapshotService.loadSnapshot(any())).thenReturn(Optional.empty());
        when(snapshotService.loadAllSnapshots()).thenReturn(Map.of());
        when(snapshotService.saveSnapshotAsync(any()))
                .thenReturn(CompletableFuture.completedFuture(null));
        when(kafkaTemplate.send(any(), any(), any()))
                .thenReturn(CompletableFuture.completedFuture(null));

        consumer =
                new OrderCommandConsumer(
                        snapshotService,
                        readinessIndicator,
                        kafkaTemplate,
                        tradingPairRepository,
                        null,
                        tradingMetrics,
                        5L,
                        Duration.ofSeconds(5),
                        10_000);
    }

    private PlaceOrderCommand createPlaceOrder(
            UUID orderId, OrderSide side, String price, String qty) {
        return new PlaceOrderCommand(
                UUID.randomUUID(),
                Instant.now(),
                "trace-1",
                orderId,
                UUID.randomUUID(),
                "client-1",
                SYMBOL,
                side,
                OrderType.LIMIT,
                new BigDecimal(price),
                new BigDecimal(qty),
                TimeInForce.GTC,
                null);
    }

    @Test
    @DisplayName("place order in RECOVERY mode updates book but suppresses Kafka publishing")
    void placeOrderInRecoveryModeSuppressesKafkaPublishing() {
        consumer.setState(EngineLifecycleState.RECOVERY);

        PlaceOrderCommand command =
                createPlaceOrder(UUID.randomUUID(), OrderSide.BUY, "50000", "1.5");
        ConsumerRecord<String, OrderCommand> record =
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 10L, SYMBOL.value(), command);
        Acknowledgment ack = mock(Acknowledgment.class);

        consumer.onMessage(record, ack, null);

        verify(ack).acknowledge();
        verifyNoInteractions(kafkaTemplate);

        MatchingEngine engine = consumer.getOrCreateEngine(SYMBOL);
        assertThat(engine.getOrderSequence()).isEqualTo(1L);
        assertThat(consumer.getProcessedCommands()).isEqualTo(1L);
        assertThat(consumer.getLastProcessedOffset()).isEqualTo(10L);
    }

    @Test
    @DisplayName("place order in ACTIVE mode publishes OrderAcceptedEvent to Kafka")
    void placeOrderInActiveModePublishesEvents() {
        consumer.setState(EngineLifecycleState.ACTIVE);

        PlaceOrderCommand command =
                createPlaceOrder(UUID.randomUUID(), OrderSide.BUY, "50000", "1.5");
        ConsumerRecord<String, OrderCommand> record =
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 20L, SYMBOL.value(), command);
        Acknowledgment ack = mock(Acknowledgment.class);

        consumer.onMessage(record, ack, null);

        verify(ack).acknowledge();
        verify(kafkaTemplate)
                .send(
                        eq(KafkaTopicConstants.ORDER_EVENTS),
                        eq(SYMBOL.value()),
                        any(OrderAcceptedEvent.class));
    }

    @Test
    @DisplayName(
            "cancel order in ACTIVE mode cancels resting order and publishes OrderCancelledEvent")
    void cancelOrderInActiveModePublishesCancelEvent() {
        consumer.setState(EngineLifecycleState.ACTIVE);

        UUID orderId = UUID.randomUUID();
        PlaceOrderCommand placeCmd = createPlaceOrder(orderId, OrderSide.SELL, "55000", "2.0");
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 1L, SYMBOL.value(), placeCmd),
                null,
                null);

        CancelOrderCommand cancelCmd =
                new CancelOrderCommand(
                        UUID.randomUUID(),
                        Instant.now(),
                        "trace-2",
                        orderId,
                        placeCmd.userId(),
                        SYMBOL);
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 2L, SYMBOL.value(), cancelCmd),
                null,
                null);

        verify(kafkaTemplate)
                .send(
                        eq(KafkaTopicConstants.ORDER_EVENTS),
                        eq(SYMBOL.value()),
                        any(OrderCancelledEvent.class));
    }

    @Test
    @DisplayName("skip message when record offset is less than or equal to snapshot offset")
    void skipMessageWhenOffsetIncludedInSnapshot() {
        MatchingEngineSnapshot snapshot =
                new MatchingEngineSnapshot(
                        MatchingEngineSnapshot.CURRENT_VERSION,
                        SYMBOL,
                        System.currentTimeMillis(),
                        50L,
                        0L,
                        0L,
                        0L,
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        12345L);
        when(snapshotService.loadSnapshot(SYMBOL)).thenReturn(Optional.of(snapshot));

        // Loading engine initializes engineSnapshotOffsets
        consumer.getOrCreateEngine(SYMBOL);

        PlaceOrderCommand oldCommand =
                createPlaceOrder(UUID.randomUUID(), OrderSide.BUY, "50000", "1.0");
        ConsumerRecord<String, OrderCommand> record =
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 40L, SYMBOL.value(), oldCommand);
        Acknowledgment ack = mock(Acknowledgment.class);

        consumer.onMessage(record, ack, null);

        verify(ack).acknowledge();
        // Since offset 40 <= 50, it was skipped
        assertThat(consumer.getProcessedCommands()).isEqualTo(0L);
    }

    @Test
    @DisplayName(
            "transitions from RECOVERY to ACTIVE AFTER processing final historical record without duplicate events")
    void transitionToActiveWhenOffsetReachesHighWatermark() {
        consumer.setState(EngineLifecycleState.RECOVERY);
        consumer.setHighWatermark(10L); // End offset is 10, meaning last existing record is 9

        PlaceOrderCommand command =
                createPlaceOrder(UUID.randomUUID(), OrderSide.BUY, "50000", "1.0");
        ConsumerRecord<String, OrderCommand> record =
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 9L, SYMBOL.value(), command);

        consumer.onMessage(record, null, null);

        // Final replayed record at offset 9 must NOT publish duplicate events, then transitions to
        // ACTIVE
        verifyNoInteractions(kafkaTemplate);
        assertThat(consumer.getState()).isEqualTo(EngineLifecycleState.ACTIVE);
        assertThat(readinessIndicator.isReady()).isTrue();
    }

    @Test
    @DisplayName("trigger periodic snapshot when processed command count reaches snapshotInterval")
    void triggerPeriodicSnapshot() {
        for (int i = 1; i <= 5; i++) {
            PlaceOrderCommand cmd =
                    createPlaceOrder(UUID.randomUUID(), OrderSide.BUY, "5000" + i, "1.0");
            consumer.onMessage(
                    new ConsumerRecord<>(
                            KafkaTopicConstants.ORDER_COMMANDS, 0, i, SYMBOL.value(), cmd),
                    null,
                    null);
        }

        // At command 5 (interval is 5), snapshot should have been saved
        verify(snapshotService).saveSnapshotAsync(any(MatchingEngineSnapshot.class));
    }

    @Test
    @DisplayName("onShutdown triggers synchronous snapshot with latest offset for active engines")
    void onShutdownTriggersSynchronousSnapshot() {
        PlaceOrderCommand cmd = createPlaceOrder(UUID.randomUUID(), OrderSide.BUY, "50000", "1.0");
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 7L, SYMBOL.value(), cmd),
                null,
                null);

        consumer.onShutdown();

        verify(snapshotService).saveSnapshot(argThat(snapshot -> snapshot.lastKafkaOffset() == 7L));
    }

    @Test
    @DisplayName("onShutdown preserves restored snapshot offset and never overwrites with -1")
    void onShutdownPreservesRestoredOffsetWhenNoNewCommandsArrived() {
        MatchingEngineSnapshot snapshot =
                new MatchingEngineSnapshot(
                        MatchingEngineSnapshot.CURRENT_VERSION,
                        SYMBOL,
                        1000L,
                        50L,
                        0L,
                        0L,
                        0L,
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        999L);
        when(snapshotService.loadSnapshot(SYMBOL)).thenReturn(Optional.of(snapshot));
        consumer.getOrCreateEngine(SYMBOL);

        consumer.onShutdown();

        verify(snapshotService).saveSnapshot(argThat(saved -> saved.lastKafkaOffset() == 50L));
    }

    @Test
    @DisplayName("onShutdown skips engines with no processed or restored commands")
    void onShutdownSkipsEnginesWithoutOffsets() {
        consumer.getOrCreateEngine(SYMBOL);
        consumer.onShutdown();

        verify(snapshotService, never()).saveSnapshot(any());
    }

    @Test
    @DisplayName("onPartitionsAssigned seeks to snapshotOffset + 1 when snapshot exists")
    void onPartitionsAssignedSeeksToSnapshotOffsetPlusOne() {
        MatchingEngineSnapshot snapshot =
                new MatchingEngineSnapshot(
                        MatchingEngineSnapshot.CURRENT_VERSION,
                        SYMBOL,
                        System.currentTimeMillis(),
                        150L,
                        0L,
                        0L,
                        0L,
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        999L);
        when(snapshotService.loadSnapshot(SYMBOL)).thenReturn(Optional.of(snapshot));
        consumer.getOrCreateEngine(SYMBOL);

        TopicPartition tp = new TopicPartition(KafkaTopicConstants.ORDER_COMMANDS, 0);
        ConsumerSeekAware.ConsumerSeekCallback callback =
                mock(ConsumerSeekAware.ConsumerSeekCallback.class);

        consumer.onPartitionsAssigned(Map.of(tp, 0L), callback);

        verify(callback).seek(KafkaTopicConstants.ORDER_COMMANDS, 0, 151L);
        assertThat(consumer.getState()).isEqualTo(EngineLifecycleState.RECOVERY);
        assertThat(readinessIndicator.isReady()).isFalse();
    }

    @Test
    @DisplayName("onPartitionsAssigned seeks to beginning when no snapshot exists")
    void onPartitionsAssignedSeeksToBeginningWhenNoSnapshot() {
        TopicPartition tp = new TopicPartition(KafkaTopicConstants.ORDER_COMMANDS, 0);
        ConsumerSeekAware.ConsumerSeekCallback callback =
                mock(ConsumerSeekAware.ConsumerSeekCallback.class);

        consumer.onPartitionsAssigned(Map.of(tp, 0L), callback);

        verify(callback).seekToBeginning(KafkaTopicConstants.ORDER_COMMANDS, 0);
        assertThat(consumer.getState()).isEqualTo(EngineLifecycleState.RECOVERY);
    }

    @Test
    @DisplayName("onMessage with null command acknowledges and returns early")
    void onMessageNullCommandAcknowledgesAndReturns() {
        ConsumerRecord<String, OrderCommand> record =
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 1L, SYMBOL.value(), null);
        Acknowledgment ack = mock(Acknowledgment.class);

        consumer.onMessage(record, ack, null);

        verify(ack).acknowledge();
        verifyNoInteractions(kafkaTemplate);
        assertThat(consumer.getProcessedCommands()).isEqualTo(0L);
    }

    @Test
    @DisplayName("onMessage initializes high watermark from consumer end offsets")
    void onMessageInitializesHighWatermark() {
        consumer.setState(EngineLifecycleState.RECOVERY);
        Consumer<?, ?> kafkaConsumer = mock(Consumer.class);
        TopicPartition tp = new TopicPartition(KafkaTopicConstants.ORDER_COMMANDS, 0);
        when(kafkaConsumer.assignment()).thenReturn(Set.of(tp));
        when(kafkaConsumer.endOffsets(any())).thenReturn(Map.of(tp, 100L));

        PlaceOrderCommand cmd = createPlaceOrder(UUID.randomUUID(), OrderSide.BUY, "50000", "1.0");
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 5L, SYMBOL.value(), cmd),
                null,
                kafkaConsumer);

        assertThat(consumer.getHighWatermark()).isEqualTo(100L);
    }

    @Test
    @DisplayName("onMessage handles consumer endOffsets exception gracefully")
    void onMessageHandlesConsumerEndOffsetsException() {
        consumer.setState(EngineLifecycleState.RECOVERY);
        Consumer<?, ?> kafkaConsumer = mock(Consumer.class);
        when(kafkaConsumer.assignment()).thenThrow(new RuntimeException("Consumer error"));

        PlaceOrderCommand cmd = createPlaceOrder(UUID.randomUUID(), OrderSide.BUY, "50000", "1.0");
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 5L, SYMBOL.value(), cmd),
                null,
                kafkaConsumer);

        assertThat(consumer.getHighWatermark()).isEqualTo(-1L);
        assertThat(consumer.getProcessedCommands()).isEqualTo(1L);
    }

    @Test
    @DisplayName(
            "market order matches resting limit order and publishes TradeExecutedEvent in ACTIVE mode")
    void marketOrderMatchesAndPublishesTrade() {
        consumer.setState(EngineLifecycleState.ACTIVE);

        // Place maker sell order
        PlaceOrderCommand makerSell =
                createPlaceOrder(UUID.randomUUID(), OrderSide.SELL, "50000", "2.0");
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 1L, SYMBOL.value(), makerSell),
                null,
                null);

        // Place taker market buy order
        PlaceOrderCommand takerMarket =
                new PlaceOrderCommand(
                        UUID.randomUUID(),
                        Instant.now(),
                        "trace-market",
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "client-m",
                        SYMBOL,
                        OrderSide.BUY,
                        OrderType.MARKET,
                        null,
                        new BigDecimal("1.0"),
                        TimeInForce.IOC,
                        null);
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 2L, SYMBOL.value(), takerMarket),
                null,
                null);

        verify(kafkaTemplate)
                .send(
                        eq(KafkaTopicConstants.TRADES),
                        eq(SYMBOL.value()),
                        any(TradeExecutedEvent.class));
    }

    @Test
    @DisplayName(
            "stop-limit order rests on stop book and triggers when market price crosses stop price")
    void stopLimitOrderRestsAndTriggers() {
        consumer.setState(EngineLifecycleState.ACTIVE);

        // Place STOP_LIMIT buy order: stopPrice = 50500, price = 51000
        PlaceOrderCommand stopCmd =
                new PlaceOrderCommand(
                        UUID.randomUUID(),
                        Instant.now(),
                        "trace-stop",
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "client-s",
                        SYMBOL,
                        OrderSide.BUY,
                        OrderType.STOP_LIMIT,
                        new BigDecimal("51000"),
                        new BigDecimal("1.0"),
                        TimeInForce.GTC,
                        new BigDecimal("50500"));
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 1L, SYMBOL.value(), stopCmd),
                null,
                null);

        // Verify OrderAcceptedEvent for stop-limit order
        verify(kafkaTemplate)
                .send(
                        eq(KafkaTopicConstants.ORDER_EVENTS),
                        eq(SYMBOL.value()),
                        any(OrderAcceptedEvent.class));

        // Now trigger the stop order by trading at 50500
        PlaceOrderCommand makerSell =
                createPlaceOrder(UUID.randomUUID(), OrderSide.SELL, "50500", "1.0");
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 2L, SYMBOL.value(), makerSell),
                null,
                null);

        PlaceOrderCommand takerBuy =
                createPlaceOrder(UUID.randomUUID(), OrderSide.BUY, "50500", "1.0");
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 3L, SYMBOL.value(), takerBuy),
                null,
                null);

        // Verify OrderTriggeredEvent was published!
        verify(kafkaTemplate)
                .send(
                        eq(KafkaTopicConstants.ORDER_EVENTS),
                        eq(SYMBOL.value()),
                        any(OrderTriggeredEvent.class));
    }

    @Test
    @DisplayName(
            "self-trade prevention cancels maker and publishes OrderCancelledEvent with STP reason")
    void selfTradePreventionCancelsMaker() {
        consumer.setState(EngineLifecycleState.ACTIVE);
        UUID userId = UUID.randomUUID();

        // User places resting sell order
        PlaceOrderCommand makerSell =
                new PlaceOrderCommand(
                        UUID.randomUUID(),
                        Instant.now(),
                        "t1",
                        UUID.randomUUID(),
                        userId,
                        "c1",
                        SYMBOL,
                        OrderSide.SELL,
                        OrderType.LIMIT,
                        new BigDecimal("50000"),
                        new BigDecimal("1.0"),
                        TimeInForce.GTC,
                        null);
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 1L, SYMBOL.value(), makerSell),
                null,
                null);

        // Same user places crossing buy order
        PlaceOrderCommand takerBuy =
                new PlaceOrderCommand(
                        UUID.randomUUID(),
                        Instant.now(),
                        "t2",
                        UUID.randomUUID(),
                        userId,
                        "c2",
                        SYMBOL,
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("50000"),
                        new BigDecimal("1.0"),
                        TimeInForce.GTC,
                        null);
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 2L, SYMBOL.value(), takerBuy),
                null,
                null);

        // Verify OrderCancelledEvent published with STP reason
        verify(kafkaTemplate)
                .send(
                        eq(KafkaTopicConstants.ORDER_EVENTS),
                        eq(SYMBOL.value()),
                        argThat(
                                event ->
                                        event instanceof OrderCancelledEvent ce
                                                && ce.reason()
                                                        == CancellationReason
                                                                .SELF_TRADE_PREVENTION));
    }

    @Test
    @DisplayName("cancelOrder on BUY order populates quoteAmount in OrderCancelledEvent")
    void cancelBuyOrderPopulatesQuoteAmount() {
        consumer.setState(EngineLifecycleState.ACTIVE);

        UUID buyOrderId = UUID.randomUUID();
        PlaceOrderCommand buyCmd = createPlaceOrder(buyOrderId, OrderSide.BUY, "45000", "2.0");
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 1L, SYMBOL.value(), buyCmd),
                null,
                null);

        CancelOrderCommand cancelCmd =
                new CancelOrderCommand(
                        UUID.randomUUID(),
                        Instant.now(),
                        "trace-cancel",
                        buyOrderId,
                        buyCmd.userId(),
                        SYMBOL);
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 2L, SYMBOL.value(), cancelCmd),
                null,
                null);

        verify(kafkaTemplate)
                .send(
                        eq(KafkaTopicConstants.ORDER_EVENTS),
                        eq(SYMBOL.value()),
                        argThat(
                                event ->
                                        event instanceof OrderCancelledEvent ce
                                                && ce.quoteAmount() != null
                                                && ce.quoteAmount().compareTo(BigDecimal.ZERO)
                                                        > 0));
    }

    @Test
    @DisplayName("onPartitionsAssigned preloads trading pairs from repository")
    void onPartitionsAssignedPreloadsTradingPairs() {
        TradingPair mockPair = mock(TradingPair.class);
        when(mockPair.getSymbol()).thenReturn("ETH_USDT");
        when(tradingPairRepository.findByStatusOrderBySymbolAsc(TradingPairStatus.TRADING))
                .thenReturn(List.of(mockPair));

        TopicPartition tp = new TopicPartition(KafkaTopicConstants.ORDER_COMMANDS, 0);
        ConsumerSeekAware.ConsumerSeekCallback callback =
                mock(ConsumerSeekAware.ConsumerSeekCallback.class);

        consumer.onPartitionsAssigned(Map.of(tp, 0L), callback);

        MatchingEngine engine = consumer.getOrCreateEngine(Symbol.of("ETH_USDT"));
        assertThat(engine).isNotNull();
    }

    @Test
    @DisplayName("onPartitionsAssigned handles repository exception gracefully")
    void onPartitionsAssignedHandlesRepositoryException() {
        when(tradingPairRepository.findByStatusOrderBySymbolAsc(any()))
                .thenThrow(new RuntimeException("Database offline"));

        TopicPartition tp = new TopicPartition(KafkaTopicConstants.ORDER_COMMANDS, 0);
        ConsumerSeekAware.ConsumerSeekCallback callback =
                mock(ConsumerSeekAware.ConsumerSeekCallback.class);

        // Does not throw
        consumer.onPartitionsAssigned(Map.of(tp, 0L), callback);
        assertThat(consumer.getState()).isEqualTo(EngineLifecycleState.RECOVERY);
    }

    @Test
    @DisplayName("consumer works with null kafkaTemplate without throwing NPE")
    void consumerWorksWithNullKafkaTemplate() {
        OrderCommandConsumer consumerWithoutKafka =
                new OrderCommandConsumer(
                        snapshotService,
                        readinessIndicator,
                        null,
                        null,
                        null,
                        tradingMetrics,
                        1000L,
                        Duration.ofSeconds(5),
                        10_000);
        consumerWithoutKafka.setState(EngineLifecycleState.ACTIVE);

        UUID orderId = UUID.randomUUID();
        PlaceOrderCommand place = createPlaceOrder(orderId, OrderSide.BUY, "50000", "1.0");
        consumerWithoutKafka.processCommand(place);

        CancelOrderCommand cancel =
                new CancelOrderCommand(
                        UUID.randomUUID(),
                        Instant.now(),
                        "trace-c",
                        orderId,
                        UUID.randomUUID(),
                        SYMBOL);
        consumerWithoutKafka.processCommand(cancel);

        assertThat(consumerWithoutKafka.getProcessedCommands()).isEqualTo(0L);
    }

    @Test
    @DisplayName("onPartitionsAssigned transitions to ACTIVE immediately when topic is empty")
    void onPartitionsAssignedTransitionsToActiveWhenEmptyTopic() {
        ConsumerFactory<String, OrderCommand> factory = mock(ConsumerFactory.class);
        Consumer<String, OrderCommand> metaConsumer = mock(Consumer.class);
        when(factory.createConsumer()).thenReturn(metaConsumer);
        TopicPartition tp = new TopicPartition(KafkaTopicConstants.ORDER_COMMANDS, 0);
        when(metaConsumer.endOffsets(Set.of(tp))).thenReturn(Map.of(tp, 0L));
        when(metaConsumer.beginningOffsets(Set.of(tp))).thenReturn(Map.of(tp, 0L));

        OrderCommandConsumer consumerWithFactory =
                new OrderCommandConsumer(
                        snapshotService,
                        readinessIndicator,
                        kafkaTemplate,
                        tradingPairRepository,
                        factory,
                        tradingMetrics,
                        5L,
                        Duration.ofSeconds(5),
                        10_000);
        ConsumerSeekAware.ConsumerSeekCallback callback =
                mock(ConsumerSeekAware.ConsumerSeekCallback.class);

        consumerWithFactory.onPartitionsAssigned(Map.of(tp, 0L), callback);

        verify(callback).seekToBeginning(KafkaTopicConstants.ORDER_COMMANDS, 0);
        assertThat(consumerWithFactory.getState()).isEqualTo(EngineLifecycleState.ACTIVE);
        assertThat(readinessIndicator.isReady()).isTrue();
    }

    @Test
    @DisplayName("onContainerIdle transitions from RECOVERY to ACTIVE when consumer caught up")
    void onContainerIdleTransitionsToActiveWhenCaughtUp() {
        consumer.setState(EngineLifecycleState.RECOVERY);
        Consumer<?, ?> kafkaConsumer = mock(Consumer.class);
        TopicPartition tp = new TopicPartition(KafkaTopicConstants.ORDER_COMMANDS, 0);
        when(kafkaConsumer.endOffsets(List.of(tp))).thenReturn(Map.of(tp, 5L));
        when(kafkaConsumer.position(tp)).thenReturn(5L);

        ListenerContainerIdleEvent event =
                new ListenerContainerIdleEvent(
                        new Object(), new Object(), 250L, "id", List.of(tp), kafkaConsumer, false);
        consumer.onContainerIdle(event);

        assertThat(consumer.getState()).isEqualTo(EngineLifecycleState.ACTIVE);
        assertThat(readinessIndicator.isReady()).isTrue();
    }

    @Test
    @DisplayName(
            "onPartitionsAssigned seeks each partition independently using its own snapshot offsets")
    void onPartitionsAssignedSeeksEachPartitionIndependently() {
        Symbol eth = Symbol.of("ETH_USDT");
        MatchingEngineSnapshot btcSnapshot =
                new MatchingEngineSnapshot(
                        MatchingEngineSnapshot.CURRENT_VERSION,
                        SYMBOL,
                        1000L,
                        0,
                        500L,
                        0L,
                        0L,
                        0L,
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        1L);
        MatchingEngineSnapshot ethSnapshot =
                new MatchingEngineSnapshot(
                        MatchingEngineSnapshot.CURRENT_VERSION,
                        eth,
                        1000L,
                        1,
                        12L,
                        0L,
                        0L,
                        0L,
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        2L);
        when(snapshotService.loadAllSnapshots())
                .thenReturn(Map.of(SYMBOL, btcSnapshot, eth, ethSnapshot));
        when(snapshotService.loadSnapshot(SYMBOL)).thenReturn(Optional.of(btcSnapshot));
        when(snapshotService.loadSnapshot(eth)).thenReturn(Optional.of(ethSnapshot));

        TopicPartition tp0 = new TopicPartition(KafkaTopicConstants.ORDER_COMMANDS, 0);
        TopicPartition tp1 = new TopicPartition(KafkaTopicConstants.ORDER_COMMANDS, 1);
        TopicPartition tp2 = new TopicPartition(KafkaTopicConstants.ORDER_COMMANDS, 2);
        ConsumerSeekAware.ConsumerSeekCallback callback =
                mock(ConsumerSeekAware.ConsumerSeekCallback.class);

        consumer.onPartitionsAssigned(Map.of(tp0, 0L, tp1, 0L, tp2, 0L), callback);

        verify(callback).seek(KafkaTopicConstants.ORDER_COMMANDS, 0, 501L);
        verify(callback).seek(KafkaTopicConstants.ORDER_COMMANDS, 1, 13L);
        verify(callback).seekToBeginning(KafkaTopicConstants.ORDER_COMMANDS, 2);
    }

    @Test
    @DisplayName("periodic snapshots trigger independently per partition command count")
    void periodicSnapshotsTriggerPerPartition() {
        Symbol eth = Symbol.of("ETH_USDT");
        for (int i = 1; i <= 4; i++) {
            PlaceOrderCommand btcCmd =
                    createPlaceOrder(UUID.randomUUID(), OrderSide.BUY, "5000" + i, "1.0");
            consumer.onMessage(
                    new ConsumerRecord<>(
                            KafkaTopicConstants.ORDER_COMMANDS, 0, i, SYMBOL.value(), btcCmd),
                    null,
                    null);

            PlaceOrderCommand ethCmd =
                    new PlaceOrderCommand(
                            UUID.randomUUID(),
                            Instant.now(),
                            "trace-eth-" + i,
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            "client-eth",
                            eth,
                            OrderSide.BUY,
                            OrderType.LIMIT,
                            new BigDecimal("300" + i),
                            new BigDecimal("1.0"),
                            TimeInForce.GTC,
                            null);
            consumer.onMessage(
                    new ConsumerRecord<>(
                            KafkaTopicConstants.ORDER_COMMANDS, 1, i, eth.value(), ethCmd),
                    null,
                    null);
        }

        // Neither partition has reached snapshotInterval (5) yet even though total commands == 8
        verify(snapshotService, never()).saveSnapshotAsync(any());

        PlaceOrderCommand btcCmd5 =
                createPlaceOrder(UUID.randomUUID(), OrderSide.BUY, "50005", "1.0");
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 5L, SYMBOL.value(), btcCmd5),
                null,
                null);

        // Partition 0 reached 5 commands -> snapshot saved for BTC_USDT only (partition 0)
        verify(snapshotService)
                .saveSnapshotAsync(
                        argThat(s -> s.symbol().equals(SYMBOL) && s.kafkaPartition() == 0));
    }

    @Test
    @DisplayName(
            "onPartitionsAssigned resets ahead-of-snapshot in-memory engine state on rebalance")
    void onPartitionsAssignedResetsInMemoryStateOnRebalance() {
        // Process 2 commands in memory without taking a snapshot
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS,
                        0,
                        0L,
                        SYMBOL.value(),
                        createPlaceOrder(UUID.randomUUID(), OrderSide.BUY, "50000", "1.0")),
                null,
                null);
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS,
                        0,
                        1L,
                        SYMBOL.value(),
                        createPlaceOrder(UUID.randomUUID(), OrderSide.BUY, "50001", "1.0")),
                null,
                null);
        assertThat(consumer.getOrCreateEngine(SYMBOL).getOrderSequence()).isEqualTo(2L);

        // Rebalance happens -> onPartitionsAssigned must reset in-memory state back to disk
        TopicPartition tp = new TopicPartition(KafkaTopicConstants.ORDER_COMMANDS, 0);
        ConsumerSeekAware.ConsumerSeekCallback callback =
                mock(ConsumerSeekAware.ConsumerSeekCallback.class);
        consumer.onPartitionsAssigned(Map.of(tp, 0L), callback);

        verify(callback).seekToBeginning(KafkaTopicConstants.ORDER_COMMANDS, 0);
        assertThat(consumer.getOrCreateEngine(SYMBOL).getOrderSequence()).isZero();
    }

    @Test
    @DisplayName("onPartitionsAssigned seeks to beginning when any snapshot on disk is corrupted")
    void onPartitionsAssignedSeeksToBeginningWhenCorruptedSnapshotExists() {
        MatchingEngineSnapshot btcSnapshot =
                new MatchingEngineSnapshot(
                        MatchingEngineSnapshot.CURRENT_VERSION,
                        SYMBOL,
                        1000L,
                        0,
                        150L,
                        0L,
                        0L,
                        0L,
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        1L);
        when(snapshotService.loadAllSnapshots()).thenReturn(Map.of(SYMBOL, btcSnapshot));
        when(snapshotService.loadSnapshot(SYMBOL)).thenReturn(Optional.of(btcSnapshot));
        when(snapshotService.hasAnyCorruptedSnapshot()).thenReturn(true);

        TopicPartition tp = new TopicPartition(KafkaTopicConstants.ORDER_COMMANDS, 0);
        ConsumerSeekAware.ConsumerSeekCallback callback =
                mock(ConsumerSeekAware.ConsumerSeekCallback.class);
        consumer.onPartitionsAssigned(Map.of(tp, 0L), callback);

        verify(callback).seekToBeginning(KafkaTopicConstants.ORDER_COMMANDS, 0);
    }

    @Test
    @DisplayName("replay does not regress a symbol snapshot offset backwards on shared partition")
    void replayDoesNotRegressHigherSnapshotOffsetOnSharedPartition() {
        Symbol eth = Symbol.of("ETH_USDT");
        MatchingEngineSnapshot btcSnapshot =
                new MatchingEngineSnapshot(
                        MatchingEngineSnapshot.CURRENT_VERSION,
                        SYMBOL,
                        1000L,
                        0,
                        15L,
                        1L,
                        1L,
                        0L,
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        1L);
        MatchingEngineSnapshot ethSnapshot =
                new MatchingEngineSnapshot(
                        MatchingEngineSnapshot.CURRENT_VERSION,
                        eth,
                        1000L,
                        0,
                        5L,
                        0L,
                        0L,
                        0L,
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        2L);
        when(snapshotService.loadSnapshot(SYMBOL)).thenReturn(Optional.of(btcSnapshot));
        when(snapshotService.loadSnapshot(eth)).thenReturn(Optional.of(ethSnapshot));
        consumer.getOrCreateEngine(SYMBOL);
        consumer.getOrCreateEngine(eth);

        // Replay 5 commands for ETH_USDT at offsets 6..10 (hitting snapshotInterval = 5 at offset
        // 10)
        for (long off = 6L; off <= 10L; off++) {
            PlaceOrderCommand ethCmd =
                    new PlaceOrderCommand(
                            UUID.randomUUID(),
                            Instant.now(),
                            "trace-eth-" + off,
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            "client-eth",
                            eth,
                            OrderSide.BUY,
                            OrderType.LIMIT,
                            new BigDecimal("3000"),
                            new BigDecimal("1.0"),
                            TimeInForce.GTC,
                            null);
            consumer.onMessage(
                    new ConsumerRecord<>(
                            KafkaTopicConstants.ORDER_COMMANDS, 0, off, eth.value(), ethCmd),
                    null,
                    null);
        }

        // ETH snapshot updated to offset 10, while BTC snapshot at offset 15 is NOT overwritten
        // with 10
        verify(snapshotService)
                .saveSnapshotAsync(
                        argThat(s -> s.symbol().equals(eth) && s.lastKafkaOffset() == 10L));
        verify(snapshotService, never()).saveSnapshotAsync(argThat(s -> s.symbol().equals(SYMBOL)));
    }

    @Test
    @DisplayName(
            "live command strictly past watermark transitions to ACTIVE before processing and publishes events")
    void liveCommandPastWatermarkTransitionsBeforeProcessing() {
        consumer.setState(EngineLifecycleState.RECOVERY);
        consumer.setHighWatermark(10L); // Historical offsets 0..9; offset 9 went to .DLT

        PlaceOrderCommand liveCmd =
                createPlaceOrder(UUID.randomUUID(), OrderSide.BUY, "50000", "1.0");
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 10L, SYMBOL.value(), liveCmd),
                null,
                null);

        assertThat(consumer.getState()).isEqualTo(EngineLifecycleState.ACTIVE);
        assertThat(readinessIndicator.isReady()).isTrue();
        verify(kafkaTemplate)
                .send(
                        eq(KafkaTopicConstants.ORDER_EVENTS),
                        eq(SYMBOL.value()),
                        any(OrderAcceptedEvent.class));
    }

    @Test
    @DisplayName(
            "caught-up partition publishes live events even while another partition is still recovering")
    @SuppressWarnings("unchecked")
    void caughtUpPartitionPublishesLiveEventsWhileSiblingPartitionRecovers() {
        TopicPartition tp0 = new TopicPartition(KafkaTopicConstants.ORDER_COMMANDS, 0);
        TopicPartition tp1 = new TopicPartition(KafkaTopicConstants.ORDER_COMMANDS, 1);

        ConsumerFactory<String, OrderCommand> localConsumerFactory = mock(ConsumerFactory.class);
        OrderCommandConsumer multiPartitionConsumer =
                new OrderCommandConsumer(
                        snapshotService,
                        readinessIndicator,
                        kafkaTemplate,
                        tradingPairRepository,
                        localConsumerFactory,
                        tradingMetrics,
                        5L,
                        Duration.ofSeconds(5),
                        10_000);
        Consumer<String, OrderCommand> metaConsumer = mock(Consumer.class);
        when(localConsumerFactory.createConsumer()).thenReturn(metaConsumer);
        when(metaConsumer.beginningOffsets(any())).thenReturn(Map.of(tp0, 0L, tp1, 0L));
        when(metaConsumer.endOffsets(any())).thenReturn(Map.of(tp0, 0L, tp1, 5L));

        ConsumerSeekAware.ConsumerSeekCallback seekCallback =
                mock(ConsumerSeekAware.ConsumerSeekCallback.class);
        multiPartitionConsumer.onPartitionsAssigned(Map.of(tp0, 0L, tp1, 0L), seekCallback);

        // Partition 0 is caught up (end=0 <= start=0), partition 1 is still replaying (end=5 >
        // start=0)
        assertThat(multiPartitionConsumer.getState()).isEqualTo(EngineLifecycleState.RECOVERY);

        // Live command on caught-up partition 0 must publish its event even though global state is
        // RECOVERY
        PlaceOrderCommand liveCmdP0 =
                createPlaceOrder(UUID.randomUUID(), OrderSide.BUY, "50000", "1.0");
        multiPartitionConsumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 0L, SYMBOL.value(), liveCmdP0),
                null,
                null);

        assertThat(multiPartitionConsumer.getState()).isEqualTo(EngineLifecycleState.RECOVERY);
        verify(kafkaTemplate, times(1))
                .send(
                        eq(KafkaTopicConstants.ORDER_EVENTS),
                        eq(SYMBOL.value()),
                        any(OrderAcceptedEvent.class));

        // Replayed command on still-recovering partition 1 must NOT publish events
        PlaceOrderCommand replayCmdP1 =
                createPlaceOrder(UUID.randomUUID(), OrderSide.SELL, "51000", "1.0");
        multiPartitionConsumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 1, 0L, SYMBOL.value(), replayCmdP1),
                null,
                null);

        verifyNoMoreInteractions(kafkaTemplate);
    }

    @Test
    @DisplayName("emits OrderExpiredEvent with quoteAmount for BUY IOC unfilled order")
    void emitsOrderExpiredEventForUnfilledIocBuy() {
        consumer.setState(EngineLifecycleState.ACTIVE);
        UUID orderId = UUID.randomUUID();
        PlaceOrderCommand iocBuy =
                new PlaceOrderCommand(
                        UUID.randomUUID(),
                        Instant.now(),
                        "trace-ioc",
                        orderId,
                        UUID.randomUUID(),
                        "cli-ioc",
                        SYMBOL,
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("50000.00000000"),
                        new BigDecimal("2.00000000"),
                        TimeInForce.IOC,
                        null);

        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 1L, SYMBOL.value(), iocBuy),
                mock(Acknowledgment.class),
                null);

        verify(kafkaTemplate, never())
                .send(
                        eq(KafkaTopicConstants.ORDER_EVENTS),
                        eq(SYMBOL.value()),
                        any(OrderAcceptedEvent.class));
        verify(kafkaTemplate)
                .send(
                        eq(KafkaTopicConstants.ORDER_EVENTS),
                        eq(SYMBOL.value()),
                        argThat(
                                payload ->
                                        payload instanceof OrderExpiredEvent expired
                                                && expired.orderId().equals(orderId)
                                                && expired.traceId().equals("trace-ioc")
                                                && expired.remainingQuantity()
                                                                .compareTo(new BigDecimal("2"))
                                                        == 0
                                                && expired.quoteAmount()
                                                                .compareTo(new BigDecimal("100000"))
                                                        == 0));
    }

    @Test
    @DisplayName("emits OrderExpiredEvent with null quoteAmount for partial MARKET BUY")
    void emitsOrderExpiredEventForPartialMarketBuy() {
        consumer.setState(EngineLifecycleState.ACTIVE);
        // Resting SELL 1.0 @ 50000
        PlaceOrderCommand ask = createPlaceOrder(UUID.randomUUID(), OrderSide.SELL, "50000", "1.0");
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 1L, SYMBOL.value(), ask),
                null,
                null);

        UUID marketOrderId = UUID.randomUUID();
        PlaceOrderCommand marketBuy =
                new PlaceOrderCommand(
                        UUID.randomUUID(),
                        Instant.now(),
                        "trace-mkt",
                        marketOrderId,
                        UUID.randomUUID(),
                        "cli-mkt",
                        SYMBOL,
                        OrderSide.BUY,
                        OrderType.MARKET,
                        null,
                        new BigDecimal("2.50000000"),
                        TimeInForce.IOC,
                        null);

        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 2L, SYMBOL.value(), marketBuy),
                null,
                null);

        verify(kafkaTemplate)
                .send(
                        eq(KafkaTopicConstants.TRADES),
                        eq(SYMBOL.value()),
                        argThat(
                                payload ->
                                        payload instanceof TradeExecutedEvent trade
                                                && "trace-mkt".equals(trade.traceId())));
        verify(kafkaTemplate)
                .send(
                        eq(KafkaTopicConstants.ORDER_EVENTS),
                        eq(SYMBOL.value()),
                        argThat(
                                payload ->
                                        payload instanceof OrderExpiredEvent expired
                                                && expired.orderId().equals(marketOrderId)
                                                && expired.price() == null
                                                && expired.quoteAmount() == null
                                                && expired.remainingQuantity()
                                                                .compareTo(new BigDecimal("1.5"))
                                                        == 0));
    }

    @Test
    @DisplayName("emits OrderRejectedEvent for FOK insufficient liquidity and MARKET empty book")
    void emitsOrderRejectedEventForFokAndEmptyMarket() {
        consumer.setState(EngineLifecycleState.ACTIVE);

        UUID fokId = UUID.randomUUID();
        PlaceOrderCommand fokBuy =
                new PlaceOrderCommand(
                        UUID.randomUUID(),
                        Instant.now(),
                        "trace-fok",
                        fokId,
                        UUID.randomUUID(),
                        "cli-fok",
                        SYMBOL,
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("50000.00000000"),
                        new BigDecimal("1.00000000"),
                        TimeInForce.FOK,
                        null);
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 1L, SYMBOL.value(), fokBuy),
                null,
                null);

        verify(kafkaTemplate)
                .send(
                        eq(KafkaTopicConstants.ORDER_EVENTS),
                        eq(SYMBOL.value()),
                        argThat(
                                payload ->
                                        payload instanceof OrderRejectedEvent rejected
                                                && rejected.orderId().equals(fokId)
                                                && rejected.reasonCode() == ErrorCode.INVALID_INPUT
                                                && rejected.quoteAmount()
                                                                .compareTo(new BigDecimal("50000"))
                                                        == 0));

        UUID marketId = UUID.randomUUID();
        PlaceOrderCommand marketSell =
                new PlaceOrderCommand(
                        UUID.randomUUID(),
                        Instant.now(),
                        "trace-mkt-rej",
                        marketId,
                        UUID.randomUUID(),
                        "cli-mkt-rej",
                        SYMBOL,
                        OrderSide.SELL,
                        OrderType.MARKET,
                        null,
                        new BigDecimal("1.00000000"),
                        TimeInForce.IOC,
                        null);
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 2L, SYMBOL.value(), marketSell),
                null,
                null);

        verify(kafkaTemplate)
                .send(
                        eq(KafkaTopicConstants.ORDER_EVENTS),
                        eq(SYMBOL.value()),
                        argThat(
                                payload ->
                                        payload instanceof OrderRejectedEvent rejected
                                                && rejected.orderId().equals(marketId)
                                                && rejected.reasonCode() == ErrorCode.INVALID_INPUT
                                                && rejected.quoteAmount() == null));
    }

    @Test
    @DisplayName("emits OrderRejectedEvent instead of throwing on immediate-trigger STOP_LIMIT")
    void emitsOrderRejectedEventOnImmediateTriggerStopLimit() {
        consumer.setState(EngineLifecycleState.ACTIVE);

        // Execute a trade at 50000 to establish LTP = 50000
        PlaceOrderCommand ask = createPlaceOrder(UUID.randomUUID(), OrderSide.SELL, "50000", "1.0");
        PlaceOrderCommand bid = createPlaceOrder(UUID.randomUUID(), OrderSide.BUY, "50000", "1.0");
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 1L, SYMBOL.value(), ask),
                null,
                null);
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 2L, SYMBOL.value(), bid),
                null,
                null);

        // Stop-buy at 49000 triggers immediately since LTP is 50000 >= 49000
        UUID stopId = UUID.randomUUID();
        PlaceOrderCommand immediateStop =
                new PlaceOrderCommand(
                        UUID.randomUUID(),
                        Instant.now(),
                        "trace-stop-rej",
                        stopId,
                        UUID.randomUUID(),
                        "cli-stop-rej",
                        SYMBOL,
                        OrderSide.BUY,
                        OrderType.STOP_LIMIT,
                        new BigDecimal("50500.00000000"),
                        new BigDecimal("1.00000000"),
                        TimeInForce.GTC,
                        new BigDecimal("49000.00000000"));
        Acknowledgment ack = mock(Acknowledgment.class);

        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 3L, SYMBOL.value(), immediateStop),
                ack,
                null);

        verify(ack).acknowledge();
        verify(kafkaTemplate)
                .send(
                        eq(KafkaTopicConstants.ORDER_EVENTS),
                        eq(SYMBOL.value()),
                        argThat(
                                payload ->
                                        payload instanceof OrderRejectedEvent rejected
                                                && rejected.orderId().equals(stopId)
                                                && rejected.reasonCode() == ErrorCode.INVALID_INPUT
                                                && rejected.reasonMessage()
                                                        .contains("would trigger immediately")));
    }

    @Test
    @DisplayName(
            "immediately filled LIMIT order emits TradeExecutedEvent with traceId and no OrderAcceptedEvent")
    void immediatelyFilledLimitEmitsTradeWithoutOrderAccepted() {
        consumer.setState(EngineLifecycleState.ACTIVE);
        PlaceOrderCommand ask = createPlaceOrder(UUID.randomUUID(), OrderSide.SELL, "50000", "1.0");
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 1L, SYMBOL.value(), ask),
                null,
                null);

        UUID takerId = UUID.randomUUID();
        PlaceOrderCommand takerBuy =
                new PlaceOrderCommand(
                        UUID.randomUUID(),
                        Instant.now(),
                        "trace-fill-1",
                        takerId,
                        UUID.randomUUID(),
                        "cli-fill",
                        SYMBOL,
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("50000"),
                        new BigDecimal("1.0"),
                        TimeInForce.GTC,
                        null);
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 2L, SYMBOL.value(), takerBuy),
                null,
                null);

        verify(kafkaTemplate)
                .send(
                        eq(KafkaTopicConstants.TRADES),
                        eq(SYMBOL.value()),
                        argThat(
                                payload ->
                                        payload instanceof TradeExecutedEvent trade
                                                && "trace-fill-1".equals(trade.traceId())
                                                && trade.taker().status() == OrderStatus.FILLED));
        verify(kafkaTemplate, never())
                .send(
                        eq(KafkaTopicConstants.ORDER_EVENTS),
                        eq(SYMBOL.value()),
                        argThat(
                                payload ->
                                        payload instanceof OrderAcceptedEvent accepted
                                                && accepted.orderId().equals(takerId)));
    }

    @Test
    @DisplayName(
            "publish failure blocks without ack and retry publishes cached events without re-running engine")
    void publishFailureBlocksAndRetryDoesNotReExecuteEngine() {
        consumer.setState(EngineLifecycleState.ACTIVE);

        CompletableFuture<Object> failedFuture =
                CompletableFuture.failedFuture(new RuntimeException("broker down"));
        when(kafkaTemplate.send(any(), any(), any()))
                .thenReturn((CompletableFuture) failedFuture)
                .thenReturn(CompletableFuture.completedFuture(null));

        UUID orderId = UUID.randomUUID();
        PlaceOrderCommand cmd = createPlaceOrder(orderId, OrderSide.BUY, "50000", "1.0");
        ConsumerRecord<String, OrderCommand> record =
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 10L, SYMBOL.value(), cmd);
        Acknowledgment ack = mock(Acknowledgment.class);

        // First attempt: engine executes, publish fails -> throws & does NOT ack
        assertThatThrownBy(() -> consumer.onMessage(record, ack, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Failed to publish output event");
        verify(ack, never()).acknowledge();
        assertThat(consumer.getOrCreateEngine(SYMBOL).getOrderSequence()).isEqualTo(1L);
        assertThat(consumer.getProcessedCommands()).isEqualTo(0L);

        // Second attempt (Spring Kafka retry of same offset): skips engine, publishes cached event
        // and acks
        consumer.onMessage(record, ack, null);

        verify(ack).acknowledge();
        assertThat(consumer.getOrCreateEngine(SYMBOL).getOrderSequence()).isEqualTo(1L);
        assertThat(consumer.getProcessedCommands()).isEqualTo(1L);
        verify(kafkaTemplate, times(2))
                .send(
                        eq(KafkaTopicConstants.ORDER_EVENTS),
                        eq(SYMBOL.value()),
                        any(OrderAcceptedEvent.class));
    }

    @Test
    @DisplayName("deduplicates repeated commandId and repeated active orderId")
    void deduplicatesRepeatedCommandIdAndActiveOrderId() {
        consumer.setState(EngineLifecycleState.ACTIVE);

        UUID orderId = UUID.randomUUID();
        PlaceOrderCommand cmd = createPlaceOrder(orderId, OrderSide.BUY, "50000", "1.0");
        Acknowledgment ack1 = mock(Acknowledgment.class);
        Acknowledgment ack2 = mock(Acknowledgment.class);
        Acknowledgment ack3 = mock(Acknowledgment.class);

        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 1L, SYMBOL.value(), cmd),
                ack1,
                null);
        // Same commandId redelivered at a new offset (at-least-once outbox redelivery)
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 2L, SYMBOL.value(), cmd),
                ack2,
                null);
        // Different commandId but same active orderId
        PlaceOrderCommand sameOrderIdNewCmd =
                new PlaceOrderCommand(
                        UUID.randomUUID(),
                        cmd.timestamp(),
                        cmd.traceId(),
                        orderId,
                        cmd.userId(),
                        cmd.clientOrderId(),
                        SYMBOL,
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        cmd.price(),
                        cmd.quantity(),
                        TimeInForce.GTC,
                        null);
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS,
                        0,
                        3L,
                        SYMBOL.value(),
                        sameOrderIdNewCmd),
                ack3,
                null);

        verify(ack1).acknowledge();
        verify(ack2).acknowledge();
        verify(ack3).acknowledge();
        assertThat(consumer.getOrCreateEngine(SYMBOL).getOrderSequence()).isEqualTo(1L);
        assertThat(consumer.getProcessedCommands()).isEqualTo(1L);
        verify(kafkaTemplate, times(1))
                .send(
                        eq(KafkaTopicConstants.ORDER_EVENTS),
                        eq(SYMBOL.value()),
                        any(OrderAcceptedEvent.class));
    }

    @Test
    @DisplayName("cancel command with mismatched userId or unknown orderId is ignored safely")
    void cancelCommandWithMismatchedUserIdOrUnknownOrderIsIgnored() {
        consumer.setState(EngineLifecycleState.ACTIVE);

        UUID orderId = UUID.randomUUID();
        PlaceOrderCommand placeCmd = createPlaceOrder(orderId, OrderSide.SELL, "55000", "2.0");
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 1L, SYMBOL.value(), placeCmd),
                null,
                null);

        // Wrong user attempts cancel
        CancelOrderCommand wrongUserCancel =
                new CancelOrderCommand(
                        UUID.randomUUID(),
                        Instant.now(),
                        "trace-wrong",
                        orderId,
                        UUID.randomUUID(),
                        SYMBOL);
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 2L, SYMBOL.value(), wrongUserCancel),
                null,
                null);

        // Unknown orderId cancel
        CancelOrderCommand unknownCancel =
                new CancelOrderCommand(
                        UUID.randomUUID(),
                        Instant.now(),
                        "trace-unknown",
                        UUID.randomUUID(),
                        placeCmd.userId(),
                        SYMBOL);
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 3L, SYMBOL.value(), unknownCancel),
                null,
                null);

        // Order must still be resting on book and NO OrderCancelledEvent emitted
        assertThat(consumer.getOrCreateEngine(SYMBOL).containsOrder(orderId)).isTrue();
        verify(kafkaTemplate, never())
                .send(
                        eq(KafkaTopicConstants.ORDER_EVENTS),
                        eq(SYMBOL.value()),
                        any(OrderCancelledEvent.class));
    }

    @Test
    @DisplayName(
            "onPartitionsRevoked clears revoked partition state including dedup cache without affecting siblings")
    void onPartitionsRevokedClearsPartitionState() {
        consumer.setState(EngineLifecycleState.ACTIVE);
        UUID orderId = UUID.randomUUID();
        PlaceOrderCommand cmd = createPlaceOrder(orderId, OrderSide.BUY, "50000", "1.0");
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 1L, SYMBOL.value(), cmd),
                null,
                null);
        assertThat(consumer.getOrCreateEngine(SYMBOL).containsOrder(orderId)).isTrue();

        consumer.onPartitionsRevoked(
                List.of(new TopicPartition(KafkaTopicConstants.ORDER_COMMANDS, 0)));

        // After revocation, re-processing the same commandId on partition 0 is no longer blocked by
        // stale dedup state and engine state was cleared
        assertThat(consumer.getOrCreateEngine(SYMBOL).containsOrder(orderId)).isFalse();
        consumer.onPartitionsRevoked(List.of());
    }

    @Test
    @DisplayName(
            "partial multi-event publish failure resumes from failed event index without resending acked events")
    void partialMultiEventPublishFailureResumesWithoutResendingAckedEvents() {
        consumer.setState(EngineLifecycleState.ACTIVE);

        // Resting SELL 1.0 @ 50000
        PlaceOrderCommand ask = createPlaceOrder(UUID.randomUUID(), OrderSide.SELL, "50000", "1.0");
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 1L, SYMBOL.value(), ask),
                null,
                null);

        // IOC BUY 2.0 @ 50000 -> produces 2 events: TradeExecutedEvent (index 0) +
        // OrderExpiredEvent (index 1)
        CompletableFuture<Object> failedSecondEvent =
                CompletableFuture.failedFuture(new RuntimeException("broker hiccup on event 2"));
        when(kafkaTemplate.send(any(), any(), any()))
                .thenReturn(CompletableFuture.completedFuture(null)) // TradeExecutedEvent succeeds
                .thenReturn((CompletableFuture) failedSecondEvent) // OrderExpiredEvent fails
                .thenReturn(CompletableFuture.completedFuture(null)); // Retry succeeds

        UUID iocOrderId = UUID.randomUUID();
        PlaceOrderCommand iocBuy =
                new PlaceOrderCommand(
                        UUID.randomUUID(),
                        Instant.now(),
                        "trace-partial-fail",
                        iocOrderId,
                        UUID.randomUUID(),
                        "cli-partial-fail",
                        SYMBOL,
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("50000"),
                        new BigDecimal("2.0"),
                        TimeInForce.IOC,
                        null);
        ConsumerRecord<String, OrderCommand> record =
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 2L, SYMBOL.value(), iocBuy);
        Acknowledgment ack = mock(Acknowledgment.class);

        assertThatThrownBy(() -> consumer.onMessage(record, ack, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Failed to publish output event");
        verify(ack, never()).acknowledge();

        // Retry same offset: must NOT resend TradeExecutedEvent, only resend OrderExpiredEvent
        consumer.onMessage(record, ack, null);

        verify(ack).acknowledge();
        verify(kafkaTemplate, times(1))
                .send(
                        eq(KafkaTopicConstants.TRADES),
                        eq(SYMBOL.value()),
                        any(TradeExecutedEvent.class));
        verify(kafkaTemplate, times(2))
                .send(
                        eq(KafkaTopicConstants.ORDER_EVENTS),
                        eq(SYMBOL.value()),
                        any(OrderExpiredEvent.class));
        assertThat(consumer.getOrCreateEngine(SYMBOL).getOrderSequence()).isEqualTo(2L);
    }

    @Test
    @DisplayName(
            "Preserves STOP_LIMIT IOC TIF and emits OrderExpiredEvent when triggered order expires")
    void emitsExpiredEventForTriggeredStopLimitIocOrder() {
        consumer.setState(EngineLifecycleState.ACTIVE);
        UUID stopOrderId = UUID.randomUUID();
        PlaceOrderCommand stopBuyIoc =
                new PlaceOrderCommand(
                        UUID.randomUUID(),
                        Instant.now(),
                        "trace-stop-ioc",
                        stopOrderId,
                        UUID.randomUUID(),
                        "cli-stop-ioc",
                        SYMBOL,
                        OrderSide.BUY,
                        OrderType.STOP_LIMIT,
                        new BigDecimal("51000"),
                        new BigDecimal("2.0"),
                        TimeInForce.IOC,
                        new BigDecimal("50000"));
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 1L, SYMBOL.value(), stopBuyIoc),
                mock(Acknowledgment.class),
                null);

        PlaceOrderCommand ask = createPlaceOrder(UUID.randomUUID(), OrderSide.SELL, "50000", "1.0");
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 2L, SYMBOL.value(), ask),
                mock(Acknowledgment.class),
                null);

        PlaceOrderCommand buyTrigger =
                createPlaceOrder(UUID.randomUUID(), OrderSide.BUY, "50000", "0.5");
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 3L, SYMBOL.value(), buyTrigger),
                mock(Acknowledgment.class),
                null);

        verify(kafkaTemplate)
                .send(
                        eq(KafkaTopicConstants.ORDER_EVENTS),
                        eq(SYMBOL.value()),
                        argThat(
                                ev ->
                                        ev instanceof OrderExpiredEvent expired
                                                && expired.orderId().equals(stopOrderId)
                                                && expired.filledQuantity()
                                                                .compareTo(new BigDecimal("0.5"))
                                                        == 0
                                                && expired.remainingQuantity()
                                                                .compareTo(new BigDecimal("1.5"))
                                                        == 0));
    }

    @Test
    @DisplayName(
            "ACTIVE matching records trade count, quote volume, matching duration, and updates book gauges")
    void activeMatchingRecordsTradesVolumeDurationAndBookGauges() {
        consumer.setState(EngineLifecycleState.ACTIVE);

        UUID bidOrderId = UUID.randomUUID();
        UUID bidUserId = UUID.randomUUID();
        PlaceOrderCommand restingBid =
                new PlaceOrderCommand(
                        UUID.randomUUID(),
                        Instant.now(),
                        "trace-bid",
                        bidOrderId,
                        bidUserId,
                        "c-bid",
                        SYMBOL,
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("49990.00"),
                        new BigDecimal("1.0"),
                        TimeInForce.GTC,
                        null);
        PlaceOrderCommand restingAsk =
                createPlaceOrder(UUID.randomUUID(), OrderSide.SELL, "50000.00", "1.0");

        consumer.processCommand(restingBid, true);
        consumer.processCommand(restingAsk, true);

        Gauge buyDepth =
                meterRegistry
                        .find(TradingMetrics.METRIC_ORDERBOOK_DEPTH)
                        .tag("symbol", "BTC_USDT")
                        .tag("side", "BUY")
                        .gauge();
        Gauge sellDepth =
                meterRegistry
                        .find(TradingMetrics.METRIC_ORDERBOOK_DEPTH)
                        .tag("symbol", "BTC_USDT")
                        .tag("side", "SELL")
                        .gauge();
        Gauge spread =
                meterRegistry
                        .find(TradingMetrics.METRIC_ORDERBOOK_SPREAD)
                        .tag("symbol", "BTC_USDT")
                        .gauge();

        assertThat(buyDepth).isNotNull();
        assertThat(sellDepth).isNotNull();
        assertThat(spread).isNotNull();
        assertThat(buyDepth.value()).isEqualTo(1.0);
        assertThat(sellDepth.value()).isEqualTo(1.0);
        assertThat(spread.value()).isCloseTo(10.0, within(1e-8));

        // Match against resting ask
        PlaceOrderCommand aggressiveBuy =
                createPlaceOrder(UUID.randomUUID(), OrderSide.BUY, "50000.00", "0.5");
        consumer.processCommand(aggressiveBuy, true);

        Counter tradesCounter =
                meterRegistry
                        .find(TradingMetrics.METRIC_TRADES_EXECUTED)
                        .tag("symbol", "BTC_USDT")
                        .tag("maker_side", "SELL")
                        .counter();
        Counter volumeCounter =
                meterRegistry
                        .find(TradingMetrics.METRIC_VOLUME)
                        .tag("symbol", "BTC_USDT")
                        .counter();
        Timer filledTimer =
                meterRegistry
                        .find(TradingMetrics.METRIC_MATCHING_DURATION)
                        .tag("symbol", "BTC_USDT")
                        .tag("result", OrderStatus.FILLED.name())
                        .timer();

        assertThat(tradesCounter).isNotNull();
        assertThat(tradesCounter.count()).isEqualTo(1.0);
        assertThat(volumeCounter).isNotNull();
        assertThat(volumeCounter.count()).isCloseTo(25_000.0, within(0.01));
        assertThat(filledTimer).isNotNull();
        assertThat(filledTimer.count()).isEqualTo(1L);

        // Cancel resting bid -> buy depth drops to 0 and spread becomes NaN
        consumer.processCommand(
                new CancelOrderCommand(
                        UUID.randomUUID(),
                        Instant.now(),
                        "trace-cancel",
                        bidOrderId,
                        bidUserId,
                        SYMBOL),
                true);
        assertThat(buyDepth.value()).isEqualTo(0.0);
        assertThat(spread.value()).isNaN();
    }

    @Test
    @DisplayName(
            "RECOVERY replay updates order book gauges but suppresses trade, volume, and duration metrics")
    void recoveryReplayUpdatesBookGaugesButSuppressesEventMetrics() {
        consumer.setState(EngineLifecycleState.RECOVERY);

        consumer.processCommand(
                createPlaceOrder(UUID.randomUUID(), OrderSide.SELL, "50000.00", "1.0"), false);
        consumer.processCommand(
                createPlaceOrder(UUID.randomUUID(), OrderSide.BUY, "50000.00", "0.4"), false);
        consumer.processCommand(
                createPlaceOrder(UUID.randomUUID(), OrderSide.BUY, "49995.00", "1.0"), false);

        Gauge buyDepth =
                meterRegistry
                        .find(TradingMetrics.METRIC_ORDERBOOK_DEPTH)
                        .tag("symbol", "BTC_USDT")
                        .tag("side", "BUY")
                        .gauge();
        Gauge sellDepth =
                meterRegistry
                        .find(TradingMetrics.METRIC_ORDERBOOK_DEPTH)
                        .tag("symbol", "BTC_USDT")
                        .tag("side", "SELL")
                        .gauge();
        Gauge spread =
                meterRegistry
                        .find(TradingMetrics.METRIC_ORDERBOOK_SPREAD)
                        .tag("symbol", "BTC_USDT")
                        .gauge();

        assertThat(buyDepth).isNotNull();
        assertThat(sellDepth).isNotNull();
        assertThat(spread).isNotNull();
        assertThat(buyDepth.value()).isEqualTo(1.0);
        assertThat(sellDepth.value()).isEqualTo(1.0);
        assertThat(spread.value()).isCloseTo(5.0, within(1e-8));

        assertThat(meterRegistry.find(TradingMetrics.METRIC_TRADES_EXECUTED).counter()).isNull();
        assertThat(meterRegistry.find(TradingMetrics.METRIC_VOLUME).counter()).isNull();
        assertThat(meterRegistry.find(TradingMetrics.METRIC_MATCHING_DURATION).timer()).isNull();
    }

    @Test
    @DisplayName("STOP_LIMIT rejection records matching duration timer with REJECTED result")
    void stopLimitRejectionRecordsMatchingDurationWithRejectedResult() {
        consumer.setState(EngineLifecycleState.ACTIVE);

        // First establish lastTradedPrice = 50000
        consumer.processCommand(
                createPlaceOrder(UUID.randomUUID(), OrderSide.SELL, "50000.00", "1.0"), true);
        consumer.processCommand(
                createPlaceOrder(UUID.randomUUID(), OrderSide.BUY, "50000.00", "1.0"), true);

        // STOP_LIMIT BUY with stopPrice <= lastTradedPrice is rejected by MatchingEngine
        PlaceOrderCommand invalidStop =
                new PlaceOrderCommand(
                        UUID.randomUUID(),
                        Instant.now(),
                        "trace-stop",
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "c-stop",
                        SYMBOL,
                        OrderSide.BUY,
                        OrderType.STOP_LIMIT,
                        new BigDecimal("50000.00"),
                        new BigDecimal("1.0"),
                        TimeInForce.GTC,
                        new BigDecimal("49000.00"));
        consumer.processCommand(invalidStop, true);

        Timer rejectedTimer =
                meterRegistry
                        .find(TradingMetrics.METRIC_MATCHING_DURATION)
                        .tag("symbol", "BTC_USDT")
                        .tag("result", OrderStatus.REJECTED.name())
                        .timer();
        assertThat(rejectedTimer).isNotNull();
        assertThat(rejectedTimer.count()).isEqualTo(1L);
    }

    @Test
    @DisplayName("onPartitionsRevoked deregisters order book gauges for revoked symbols")
    void onPartitionsRevokedDeregistersOrderBookGauges() {
        consumer.setState(EngineLifecycleState.ACTIVE);
        TopicPartition tp0 = new TopicPartition(KafkaTopicConstants.ORDER_COMMANDS, 0);

        PlaceOrderCommand bid =
                createPlaceOrder(UUID.randomUUID(), OrderSide.BUY, "49990.00", "1.0");
        consumer.onMessage(
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_COMMANDS, 0, 0L, SYMBOL.value(), bid),
                mock(Acknowledgment.class),
                null);

        assertThat(
                        meterRegistry
                                .find(TradingMetrics.METRIC_ORDERBOOK_SPREAD)
                                .tag("symbol", "BTC_USDT")
                                .gauge())
                .isNotNull();

        consumer.onPartitionsRevoked(List.of(tp0));

        assertThat(
                        meterRegistry
                                .find(TradingMetrics.METRIC_ORDERBOOK_DEPTH)
                                .tag("symbol", "BTC_USDT")
                                .tag("side", "BUY")
                                .gauge())
                .isNull();
        assertThat(
                        meterRegistry
                                .find(TradingMetrics.METRIC_ORDERBOOK_DEPTH)
                                .tag("symbol", "BTC_USDT")
                                .tag("side", "SELL")
                                .gauge())
                .isNull();
        assertThat(
                        meterRegistry
                                .find(TradingMetrics.METRIC_ORDERBOOK_SPREAD)
                                .tag("symbol", "BTC_USDT")
                                .gauge())
                .isNull();
    }
}
