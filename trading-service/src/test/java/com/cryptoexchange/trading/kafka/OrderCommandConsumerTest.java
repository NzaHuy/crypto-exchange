package com.cryptoexchange.trading.kafka;

import static org.assertj.core.api.Assertions.assertThat;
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
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.event.OrderAcceptedEvent;
import com.cryptoexchange.common.event.OrderCancelledEvent;
import com.cryptoexchange.common.event.OrderTriggeredEvent;
import com.cryptoexchange.common.event.TradeExecutedEvent;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.trading.domain.TradingPair;
import com.cryptoexchange.trading.domain.TradingPairStatus;
import com.cryptoexchange.trading.engine.EngineLifecycleState;
import com.cryptoexchange.trading.engine.MatchingEngine;
import com.cryptoexchange.trading.health.EngineReadinessIndicator;
import com.cryptoexchange.trading.repository.TradingPairRepository;
import com.cryptoexchange.trading.snapshot.MatchingEngineSnapshot;
import com.cryptoexchange.trading.snapshot.SnapshotService;
import java.math.BigDecimal;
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
    private OrderCommandConsumer consumer;

    @BeforeEach
    void setUp() {
        snapshotService = mock(SnapshotService.class);
        readinessIndicator = new EngineReadinessIndicator();
        kafkaTemplate = mock(KafkaTemplate.class);
        tradingPairRepository = mock(TradingPairRepository.class);

        when(snapshotService.loadSnapshot(any())).thenReturn(Optional.empty());
        when(snapshotService.loadAllSnapshots()).thenReturn(Map.of());
        when(snapshotService.saveSnapshotAsync(any()))
                .thenReturn(CompletableFuture.completedFuture(null));

        consumer =
                new OrderCommandConsumer(
                        snapshotService,
                        readinessIndicator,
                        kafkaTemplate,
                        tradingPairRepository,
                        null,
                        5L);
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
                        UUID.randomUUID(),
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
                        UUID.randomUUID(),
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
                        snapshotService, readinessIndicator, null, null, null, 1000L);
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
                        5L);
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
                        5L);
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
}
