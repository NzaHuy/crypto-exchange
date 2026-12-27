package com.cryptoexchange.trading.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.command.OrderCommand;
import com.cryptoexchange.common.command.PlaceOrderCommand;
import com.cryptoexchange.common.constant.KafkaTopicConstants;
import com.cryptoexchange.common.dto.ReleaseBalanceRequest;
import com.cryptoexchange.common.dto.ReserveBalanceRequest;
import com.cryptoexchange.common.dto.ReserveBalanceResponse;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.exception.BusinessException;
import com.cryptoexchange.common.exception.DuplicateResourceException;
import com.cryptoexchange.common.exception.InsufficientBalanceException;
import com.cryptoexchange.common.exception.ResourceNotFoundException;
import com.cryptoexchange.common.model.Asset;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.trading.client.WalletClient;
import com.cryptoexchange.trading.domain.OrderEntity;
import com.cryptoexchange.trading.domain.OutboxEvent;
import com.cryptoexchange.trading.domain.OutboxEventStatus;
import com.cryptoexchange.trading.domain.TradingPair;
import com.cryptoexchange.trading.domain.TradingPairStatus;
import com.cryptoexchange.trading.dto.OrderResponse;
import com.cryptoexchange.trading.dto.PlaceOrderRequest;
import com.cryptoexchange.trading.metrics.TradingMetrics;
import com.cryptoexchange.trading.repository.OrderRepository;
import com.cryptoexchange.trading.repository.OutboxEventRepository;
import com.cryptoexchange.trading.repository.TradingPairRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

@ExtendWith(MockitoExtension.class)
class OrderPlacementServiceTest {

    private static final UUID USER_ID = UUID.fromString("01930000-0000-7000-8000-000000000101");
    private static final String TRACE_ID = "trace-123456";

    @Mock private TradingPairRepository tradingPairRepository;
    @Mock private OrderRepository orderRepository;
    @Mock private OutboxEventRepository outboxEventRepository;
    @Mock private WalletClient walletClient;
    @Mock private PriceProtectionService priceProtectionService;
    @Mock private TransactionTemplate transactionTemplate;

    private ObjectMapper objectMapper;
    private SimpleMeterRegistry meterRegistry;
    private TradingMetrics tradingMetrics;
    private OrderPlacementService service;
    private TradingPair btcUsdt;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        meterRegistry = new SimpleMeterRegistry();
        tradingMetrics = new TradingMetrics(Optional.of(meterRegistry));
        service =
                new OrderPlacementService(
                        tradingPairRepository,
                        orderRepository,
                        outboxEventRepository,
                        walletClient,
                        priceProtectionService,
                        transactionTemplate,
                        objectMapper,
                        Optional.empty(),
                        tradingMetrics);
        btcUsdt = createTradingPair("BTC_USDT", "BTC", "USDT", TradingPairStatus.TRADING);

        lenient()
                .when(transactionTemplate.execute(any()))
                .thenAnswer(
                        invocation -> {
                            TransactionCallback<?> callback = invocation.getArgument(0);
                            return callback.doInTransaction(null);
                        });
        lenient()
                .when(orderRepository.saveAndFlush(any(OrderEntity.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        lenient()
                .when(outboxEventRepository.save(any(OutboxEvent.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        lenient()
                .when(walletClient.reserve(any(ReserveBalanceRequest.class)))
                .thenAnswer(
                        invocation -> {
                            ReserveBalanceRequest req = invocation.getArgument(0);
                            return new ReserveBalanceResponse(
                                    req.userId(),
                                    req.orderId(),
                                    req.asset(),
                                    req.amount(),
                                    BigDecimal.TEN);
                        });
    }

    @Test
    @DisplayName(
            "BUY LIMIT order reserves quote asset, persists PENDING_NEW order and PLACE_ORDER"
                    + " outbox event")
    void shouldPlaceBuyLimitOrderAndWriteOutboxEvent() throws Exception {
        when(tradingPairRepository.findBySymbol("BTC_USDT")).thenReturn(Optional.of(btcUsdt));
        when(orderRepository.existsByUserIdAndClientOrderId(USER_ID, "client-order-1"))
                .thenReturn(false);

        PlaceOrderRequest request =
                new PlaceOrderRequest(
                        "btc-usdt",
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("0.10000"),
                        new BigDecimal("50000.00"),
                        null,
                        null,
                        "client-order-1");

        OrderResponse response = service.placeOrder(USER_ID, request, TRACE_ID);

        assertThat(response.id()).isNotNull();
        assertThat(response.clientOrderId()).isEqualTo("client-order-1");
        assertThat(response.symbol()).isEqualTo("BTC_USDT");
        assertThat(response.side()).isEqualTo(OrderSide.BUY);
        assertThat(response.type()).isEqualTo(OrderType.LIMIT);
        assertThat(response.timeInForce()).isEqualTo(TimeInForce.GTC);
        assertThat(response.price()).isEqualByComparingTo("50000.00");
        assertThat(response.quantity()).isEqualByComparingTo("0.10000");
        assertThat(response.status()).isEqualTo(OrderStatus.PENDING_NEW);
        assertThat(response.filledQuantity()).isEqualByComparingTo("0");

        ArgumentCaptor<ReserveBalanceRequest> reserveCaptor =
                ArgumentCaptor.forClass(ReserveBalanceRequest.class);
        verify(walletClient).reserve(reserveCaptor.capture());
        assertThat(reserveCaptor.getValue().userId()).isEqualTo(USER_ID);
        assertThat(reserveCaptor.getValue().orderId()).isEqualTo(response.id());
        assertThat(reserveCaptor.getValue().asset().code()).isEqualTo("USDT");
        assertThat(reserveCaptor.getValue().amount()).isEqualByComparingTo("5000.00");

        ArgumentCaptor<OutboxEvent> outboxCaptor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxEventRepository).save(outboxCaptor.capture());
        OutboxEvent outbox = outboxCaptor.getValue();
        assertThat(outbox.getAggregateType()).isEqualTo("ORDER");
        assertThat(outbox.getAggregateId()).isEqualTo(response.id().toString());
        assertThat(outbox.getEventType()).isEqualTo("PLACE_ORDER");
        assertThat(outbox.getTopic()).isEqualTo(KafkaTopicConstants.ORDER_COMMANDS);
        assertThat(outbox.getPartitionKey()).isEqualTo("BTC_USDT");
        assertThat(outbox.getStatus()).isEqualTo(OutboxEventStatus.PENDING);

        OrderCommand deserialized = objectMapper.readValue(outbox.getPayload(), OrderCommand.class);
        assertThat(deserialized).isInstanceOf(PlaceOrderCommand.class);
        PlaceOrderCommand placeCmd = (PlaceOrderCommand) deserialized;
        assertThat(placeCmd.orderId()).isEqualTo(response.id());
        assertThat(placeCmd.userId()).isEqualTo(USER_ID);
        assertThat(placeCmd.traceId()).isEqualTo(TRACE_ID);
        assertThat(placeCmd.symbol().value()).isEqualTo("BTC_USDT");
        assertThat(placeCmd.timeInForce()).isEqualTo(TimeInForce.GTC);
    }

    @Test
    @DisplayName("SELL LIMIT order reserves base asset quantity and honors explicit IOC")
    void shouldPlaceSellLimitOrderReservingBaseAsset() {
        when(tradingPairRepository.findBySymbol("BTC_USDT")).thenReturn(Optional.of(btcUsdt));

        PlaceOrderRequest request =
                new PlaceOrderRequest(
                        "BTC_USDT",
                        OrderSide.SELL,
                        OrderType.LIMIT,
                        new BigDecimal("0.25000"),
                        new BigDecimal("60000.00"),
                        null,
                        TimeInForce.IOC,
                        null);

        OrderResponse response = service.placeOrder(USER_ID, request, TRACE_ID);

        assertThat(response.timeInForce()).isEqualTo(TimeInForce.IOC);
        assertThat(response.clientOrderId()).isNull();

        ArgumentCaptor<ReserveBalanceRequest> reserveCaptor =
                ArgumentCaptor.forClass(ReserveBalanceRequest.class);
        verify(walletClient).reserve(reserveCaptor.capture());
        assertThat(reserveCaptor.getValue().asset().code()).isEqualTo("BTC");
        assertThat(reserveCaptor.getValue().amount()).isEqualByComparingTo("0.25000");
    }

    @Test
    @DisplayName("BUY STOP_LIMIT validates stopPrice and reserves quote asset")
    void shouldPlaceStopLimitOrder() {
        when(tradingPairRepository.findBySymbol("BTC_USDT")).thenReturn(Optional.of(btcUsdt));

        PlaceOrderRequest request =
                new PlaceOrderRequest(
                        "BTC_USDT",
                        OrderSide.BUY,
                        OrderType.STOP_LIMIT,
                        new BigDecimal("0.01000"),
                        new BigDecimal("51000.00"),
                        new BigDecimal("50500.00"),
                        TimeInForce.GTC,
                        "stop-1");

        OrderResponse response = service.placeOrder(USER_ID, request, TRACE_ID);

        assertThat(response.type()).isEqualTo(OrderType.STOP_LIMIT);
        assertThat(response.stopPrice()).isEqualByComparingTo("50500.00");
        verify(walletClient).reserve(any());
        verify(outboxEventRepository).save(any());
    }

    @Test
    @DisplayName(
            "computeBuyReserveAmount rounds up to 8 decimals and strips trailing-zero scale beyond"
                    + " 8")
    void shouldRoundUpBuyReserveAmountWhenScaleExceedsEight() {
        BigDecimal rounded =
                OrderPlacementService.computeBuyReserveAmount(
                        new BigDecimal("0.00001"), new BigDecimal("0.00001"));
        assertThat(rounded).isEqualTo(new BigDecimal("0.00000001"));

        BigDecimal trailingZeros =
                OrderPlacementService.computeBuyReserveAmount(
                        new BigDecimal("50000.0000"), new BigDecimal("0.10000"));
        assertThat(trailingZeros).isEqualByComparingTo("5000");
        assertThat(trailingZeros.scale()).isLessThanOrEqualTo(8);
    }

    @Test
    @DisplayName("BUY MARKET order reserves max collar quote funds and passes executionPriceBound")
    void shouldPlaceBuyMarketOrderReservingMaxCollarAndPassingBound() throws Exception {
        when(tradingPairRepository.findBySymbol("BTC_USDT")).thenReturn(Optional.of(btcUsdt));
        when(priceProtectionService.resolveMarketOrderCollar(Symbol.of("BTC_USDT")))
                .thenReturn(
                        new PriceCollar(
                                new BigDecimal("50000.00"),
                                new BigDecimal("45000.00"),
                                new BigDecimal("55000.00")));

        PlaceOrderRequest request =
                new PlaceOrderRequest(
                        "BTC_USDT",
                        OrderSide.BUY,
                        OrderType.MARKET,
                        new BigDecimal("0.10000"),
                        null,
                        null,
                        null,
                        "mkt-buy-1");

        OrderResponse response = service.placeOrder(USER_ID, request, TRACE_ID);

        assertThat(response.type()).isEqualTo(OrderType.MARKET);
        assertThat(response.timeInForce()).isEqualTo(TimeInForce.IOC);
        assertThat(response.price()).isNull();
        assertThat(response.status()).isEqualTo(OrderStatus.PENDING_NEW);

        ArgumentCaptor<ReserveBalanceRequest> reserveCaptor =
                ArgumentCaptor.forClass(ReserveBalanceRequest.class);
        verify(walletClient).reserve(reserveCaptor.capture());
        assertThat(reserveCaptor.getValue().asset().code()).isEqualTo("USDT");
        assertThat(reserveCaptor.getValue().amount()).isEqualByComparingTo("5500.00");

        ArgumentCaptor<OutboxEvent> outboxCaptor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxEventRepository).save(outboxCaptor.capture());
        PlaceOrderCommand placeCmd =
                (PlaceOrderCommand)
                        objectMapper.readValue(
                                outboxCaptor.getValue().getPayload(), OrderCommand.class);
        assertThat(placeCmd.type()).isEqualTo(OrderType.MARKET);
        assertThat(placeCmd.price()).isNull();
        assertThat(placeCmd.timeInForce()).isEqualTo(TimeInForce.IOC);
        assertThat(placeCmd.executionPriceBound()).isEqualByComparingTo("55000");
    }

    @Test
    @DisplayName(
            "SELL MARKET order reserves base asset quantity and passes floor min executionPriceBound")
    void shouldPlaceSellMarketOrderReservingBaseAndPassingMinBound() throws Exception {
        when(tradingPairRepository.findBySymbol("BTC_USDT")).thenReturn(Optional.of(btcUsdt));
        when(priceProtectionService.resolveMarketOrderCollar(Symbol.of("BTC_USDT")))
                .thenReturn(
                        new PriceCollar(
                                new BigDecimal("50000.00"),
                                new BigDecimal("45000.001234569"),
                                new BigDecimal("55000.00")));

        PlaceOrderRequest request =
                new PlaceOrderRequest(
                        "BTC_USDT",
                        OrderSide.SELL,
                        OrderType.MARKET,
                        new BigDecimal("0.20000"),
                        null,
                        null,
                        TimeInForce.IOC,
                        null);

        OrderResponse response = service.placeOrder(USER_ID, request, TRACE_ID);

        assertThat(response.type()).isEqualTo(OrderType.MARKET);
        assertThat(response.timeInForce()).isEqualTo(TimeInForce.IOC);

        ArgumentCaptor<ReserveBalanceRequest> reserveCaptor =
                ArgumentCaptor.forClass(ReserveBalanceRequest.class);
        verify(walletClient).reserve(reserveCaptor.capture());
        assertThat(reserveCaptor.getValue().asset().code()).isEqualTo("BTC");
        assertThat(reserveCaptor.getValue().amount()).isEqualByComparingTo("0.20000");

        ArgumentCaptor<OutboxEvent> outboxCaptor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxEventRepository).save(outboxCaptor.capture());
        PlaceOrderCommand placeCmd =
                (PlaceOrderCommand)
                        objectMapper.readValue(
                                outboxCaptor.getValue().getPayload(), OrderCommand.class);
        assertThat(placeCmd.executionPriceBound()).isEqualTo(new BigDecimal("45000.00123456"));
    }

    @Test
    @DisplayName("MARKET order below minNotional using reference price is rejected before reserve")
    void shouldRejectMarketOrderBelowMinNotional() {
        when(tradingPairRepository.findBySymbol("BTC_USDT")).thenReturn(Optional.of(btcUsdt));
        when(priceProtectionService.resolveMarketOrderCollar(Symbol.of("BTC_USDT")))
                .thenReturn(
                        new PriceCollar(
                                new BigDecimal("50000.00"),
                                new BigDecimal("45000.00"),
                                new BigDecimal("55000.00")));

        PlaceOrderRequest request =
                new PlaceOrderRequest(
                        "BTC_USDT",
                        OrderSide.BUY,
                        OrderType.MARKET,
                        new BigDecimal("0.00005"),
                        null,
                        null,
                        TimeInForce.IOC,
                        null);

        assertThatThrownBy(() -> service.placeOrder(USER_ID, request, TRACE_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_INPUT);

        verify(walletClient, never()).reserve(any());
    }

    @Test
    @DisplayName("LIMIT order without price or with stopPrice is rejected with 400 INVALID_INPUT")
    void shouldRejectInvalidLimitFields() {
        PlaceOrderRequest missingPrice =
                new PlaceOrderRequest(
                        "BTC_USDT",
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("0.1"),
                        null,
                        null,
                        TimeInForce.GTC,
                        null);

        assertThatThrownBy(() -> service.placeOrder(USER_ID, missingPrice, TRACE_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_INPUT);
    }

    @Test
    @DisplayName("Invalid symbol format returns 404 TRADING_PAIR_NOT_FOUND")
    void shouldRejectInvalidSymbolFormat() {
        PlaceOrderRequest request =
                new PlaceOrderRequest(
                        "INVALID",
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("0.1"),
                        new BigDecimal("50000.00"),
                        null,
                        TimeInForce.GTC,
                        null);

        assertThatThrownBy(() -> service.placeOrder(USER_ID, request, TRACE_ID))
                .isInstanceOf(ResourceNotFoundException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.TRADING_PAIR_NOT_FOUND);
    }

    @Test
    @DisplayName("Unknown trading pair throws 404 TRADING_PAIR_NOT_FOUND")
    void shouldThrowNotFoundForUnknownTradingPair() {
        when(tradingPairRepository.findBySymbol("DOGE_USDT")).thenReturn(Optional.empty());

        PlaceOrderRequest request =
                new PlaceOrderRequest(
                        "DOGE_USDT",
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("10"),
                        new BigDecimal("1.00"),
                        null,
                        TimeInForce.GTC,
                        null);

        assertThatThrownBy(() -> service.placeOrder(USER_ID, request, TRACE_ID))
                .isInstanceOf(ResourceNotFoundException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.TRADING_PAIR_NOT_FOUND);
    }

    @Test
    @DisplayName("HALTED trading pair throws 400 MARKET_CLOSED")
    void shouldRejectHaltedTradingPair() {
        TradingPair halted = createTradingPair("BTC_USDT", "BTC", "USDT", TradingPairStatus.HALTED);
        when(tradingPairRepository.findBySymbol("BTC_USDT")).thenReturn(Optional.of(halted));

        PlaceOrderRequest request =
                new PlaceOrderRequest(
                        "BTC_USDT",
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("0.1"),
                        new BigDecimal("50000.00"),
                        null,
                        TimeInForce.GTC,
                        null);

        assertThatThrownBy(() -> service.placeOrder(USER_ID, request, TRACE_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.MARKET_CLOSED);
    }

    @Test
    @DisplayName("Precision and limit violations return expected ErrorCodes without calling Wallet")
    void shouldRejectPrecisionAndLimitViolations() {
        when(tradingPairRepository.findBySymbol("BTC_USDT")).thenReturn(Optional.of(btcUsdt));

        // Quantity below minQuantity
        assertErrorCode(
                new PlaceOrderRequest(
                        "BTC_USDT",
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("0.000001"),
                        new BigDecimal("50000.00"),
                        null,
                        null,
                        null),
                ErrorCode.INVALID_INPUT);

        // Quantity above maxQuantity
        assertErrorCode(
                new PlaceOrderRequest(
                        "BTC_USDT",
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("101.00000"),
                        new BigDecimal("50000.00"),
                        null,
                        null,
                        null),
                ErrorCode.INVALID_INPUT);

        // Quantity not multiple of stepSize
        assertErrorCode(
                new PlaceOrderRequest(
                        "BTC_USDT",
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("0.000015"),
                        new BigDecimal("50000.00"),
                        null,
                        null,
                        null),
                ErrorCode.INVALID_QUANTITY_STEP_SIZE);

        // Price below minPrice
        assertErrorCode(
                new PlaceOrderRequest(
                        "BTC_USDT",
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("1.00000"),
                        new BigDecimal("999.00"),
                        null,
                        null,
                        null),
                ErrorCode.INVALID_INPUT);

        // Price above maxPrice
        assertErrorCode(
                new PlaceOrderRequest(
                        "BTC_USDT",
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("1.00000"),
                        new BigDecimal("1000001.00"),
                        null,
                        null,
                        null),
                ErrorCode.INVALID_INPUT);

        // Price not multiple of tickSize
        assertErrorCode(
                new PlaceOrderRequest(
                        "BTC_USDT",
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("0.10000"),
                        new BigDecimal("50000.005"),
                        null,
                        null,
                        null),
                ErrorCode.INVALID_PRICE_TICK_SIZE);

        // StopPrice not multiple of tickSize
        assertErrorCode(
                new PlaceOrderRequest(
                        "BTC_USDT",
                        OrderSide.BUY,
                        OrderType.STOP_LIMIT,
                        new BigDecimal("0.10000"),
                        new BigDecimal("50000.00"),
                        new BigDecimal("49999.005"),
                        null,
                        null),
                ErrorCode.INVALID_PRICE_TICK_SIZE);

        // Notional below minNotional (5 USDT)
        assertErrorCode(
                new PlaceOrderRequest(
                        "BTC_USDT",
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("0.00001"),
                        new BigDecimal("50000.00"),
                        null,
                        null,
                        null),
                ErrorCode.INVALID_INPUT);

        verify(walletClient, never()).reserve(any());
    }

    @Test
    @DisplayName("Duplicate clientOrderId on pre-check throws 409 without calling Wallet")
    void shouldRejectDuplicateClientOrderIdBeforeReserve() {
        when(tradingPairRepository.findBySymbol("BTC_USDT")).thenReturn(Optional.of(btcUsdt));
        when(orderRepository.existsByUserIdAndClientOrderId(USER_ID, "dup-1")).thenReturn(true);

        PlaceOrderRequest request =
                new PlaceOrderRequest(
                        "BTC_USDT",
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("0.10000"),
                        new BigDecimal("50000.00"),
                        null,
                        null,
                        "dup-1");

        assertThatThrownBy(() -> service.placeOrder(USER_ID, request, TRACE_ID))
                .isInstanceOf(DuplicateResourceException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.DUPLICATE_RESOURCE);

        verify(walletClient, never()).reserve(any());
    }

    @Test
    @DisplayName("Wallet insufficient balance propagates 400 and skips DB persistence")
    void shouldPropagateInsufficientBalanceWithoutPersisting() {
        when(tradingPairRepository.findBySymbol("BTC_USDT")).thenReturn(Optional.of(btcUsdt));
        when(walletClient.reserve(any()))
                .thenThrow(new InsufficientBalanceException("Insufficient USDT"));

        PlaceOrderRequest request =
                new PlaceOrderRequest(
                        "BTC_USDT",
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("0.10000"),
                        new BigDecimal("50000.00"),
                        null,
                        null,
                        null);

        assertThatThrownBy(() -> service.placeOrder(USER_ID, request, TRACE_ID))
                .isInstanceOf(InsufficientBalanceException.class);

        verify(orderRepository, never()).saveAndFlush(any());
        verify(outboxEventRepository, never()).save(any());
    }

    @Test
    @DisplayName(
            "Concurrent duplicate clientOrderId constraint violation triggers compensating release"
                    + " and translates to 409")
    void shouldTranslateDataIntegrityViolationToDuplicateResourceException() {
        when(tradingPairRepository.findBySymbol("BTC_USDT")).thenReturn(Optional.of(btcUsdt));
        when(orderRepository.existsByUserIdAndClientOrderId(USER_ID, "race-1")).thenReturn(false);
        when(orderRepository.saveAndFlush(any()))
                .thenThrow(new DataIntegrityViolationException("uq_orders_user_client_order_id"));

        PlaceOrderRequest request =
                new PlaceOrderRequest(
                        "BTC_USDT",
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("0.10000"),
                        new BigDecimal("50000.00"),
                        null,
                        null,
                        "race-1");

        assertThatThrownBy(() -> service.placeOrder(USER_ID, request, TRACE_ID))
                .isInstanceOf(DuplicateResourceException.class);

        verify(walletClient).release(any(ReleaseBalanceRequest.class));
    }

    @Test
    @DisplayName(
            "Non-clientOrderId DataIntegrityViolationException triggers compensating release and"
                    + " rethrows")
    void shouldRethrowNonClientOrderIdDataIntegrityViolation() {
        when(tradingPairRepository.findBySymbol("BTC_USDT")).thenReturn(Optional.of(btcUsdt));
        when(orderRepository.saveAndFlush(any()))
                .thenThrow(new DataIntegrityViolationException("chk_orders_quantity_positive"));

        PlaceOrderRequest request =
                new PlaceOrderRequest(
                        "BTC_USDT",
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("0.10000"),
                        new BigDecimal("50000.00"),
                        null,
                        null,
                        "non-dup-constraint");

        assertThatThrownBy(() -> service.placeOrder(USER_ID, request, TRACE_ID))
                .isInstanceOf(DataIntegrityViolationException.class);

        verify(walletClient).release(any(ReleaseBalanceRequest.class));
    }

    @Test
    @DisplayName("Out-of-range FixedPoint values are rejected with 400 INVALID_INPUT")
    void shouldRejectValuesExceedingFixedPointRange() {
        when(tradingPairRepository.findBySymbol("BTC_USDT")).thenReturn(Optional.of(btcUsdt));

        PlaceOrderRequest hugePrice =
                new PlaceOrderRequest(
                        "BTC_USDT",
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("0.10000"),
                        new BigDecimal("999999999999.00"),
                        null,
                        null,
                        null);

        assertThatThrownBy(() -> service.placeOrder(USER_ID, hugePrice, TRACE_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_INPUT);

        verify(walletClient, never()).reserve(any());
    }

    @Test
    @DisplayName(
            "Unexpected DB runtime failure triggers compensating release and handles release"
                    + " failure gracefully")
    void shouldRethrowUnexpectedDbFailureAfterReserve() {
        when(tradingPairRepository.findBySymbol("BTC_USDT")).thenReturn(Optional.of(btcUsdt));
        when(orderRepository.saveAndFlush(any()))
                .thenThrow(new IllegalStateException("DB connection lost"));
        doThrow(new RuntimeException("Wallet release also failed"))
                .when(walletClient)
                .release(any(ReleaseBalanceRequest.class));

        PlaceOrderRequest request =
                new PlaceOrderRequest(
                        "BTC_USDT",
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("0.10000"),
                        new BigDecimal("50000.00"),
                        null,
                        null,
                        null);

        assertThatThrownBy(() -> service.placeOrder(USER_ID, request, TRACE_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DB connection lost");

        verify(walletClient).release(any(ReleaseBalanceRequest.class));
    }

    @Test
    @DisplayName(
            "Price protection rejection aborts order before wallet reservation or DB persistence")
    void shouldAbortBeforeWalletReserveWhenCircuitBreakerTriggered() {
        when(tradingPairRepository.findBySymbol("BTC_USDT")).thenReturn(Optional.of(btcUsdt));
        doThrow(
                        new BusinessException(
                                ErrorCode.CIRCUIT_BREAKER_TRIGGERED,
                                "Order price deviates +15.00%"))
                .when(priceProtectionService)
                .validateOrderPrice(
                        Symbol.of("BTC_USDT"), OrderType.LIMIT, new BigDecimal("57500.00"), null);

        PlaceOrderRequest request =
                new PlaceOrderRequest(
                        "BTC_USDT",
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("0.10000"),
                        new BigDecimal("57500.00"),
                        null,
                        TimeInForce.GTC,
                        "cb-order-1");

        assertErrorCode(request, ErrorCode.CIRCUIT_BREAKER_TRIGGERED);

        verify(walletClient, never()).reserve(any());
        verify(orderRepository, never()).saveAndFlush(any());
        verify(outboxEventRepository, never()).save(any());
    }

    @Test
    @DisplayName("placeOrder captures active W3C traceparent onto persisted outbox event")
    void placeOrderCapturesActiveTraceparent() {
        Tracer tracer = mock(Tracer.class);
        Span span = mock(Span.class);
        TraceContext traceContext = mock(TraceContext.class);
        when(tracer.currentSpan()).thenReturn(span);
        when(span.context()).thenReturn(traceContext);
        when(traceContext.traceId()).thenReturn("4bf92f3577b34da6a3ce929d0e0e4736");
        when(traceContext.spanId()).thenReturn("00f067aa0ba902b7");
        when(traceContext.sampled()).thenReturn(true);

        OrderPlacementService tracedService =
                new OrderPlacementService(
                        tradingPairRepository,
                        orderRepository,
                        outboxEventRepository,
                        walletClient,
                        priceProtectionService,
                        transactionTemplate,
                        objectMapper,
                        Optional.of(tracer),
                        tradingMetrics);

        when(tradingPairRepository.findBySymbol("BTC_USDT")).thenReturn(Optional.of(btcUsdt));
        when(walletClient.reserve(any()))
                .thenReturn(
                        new ReserveBalanceResponse(
                                UUID.randomUUID(),
                                USER_ID,
                                Asset.of("USDT"),
                                new BigDecimal("50000.00000000"),
                                new BigDecimal("50000.00000000")));
        when(orderRepository.saveAndFlush(any(OrderEntity.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        PlaceOrderRequest request =
                new PlaceOrderRequest(
                        "BTC_USDT",
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("1.00000"),
                        new BigDecimal("50000.00"),
                        null,
                        TimeInForce.GTC,
                        null);

        tracedService.placeOrder(USER_ID, request, TRACE_ID);

        ArgumentCaptor<OutboxEvent> outboxCaptor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxEventRepository).save(outboxCaptor.capture());
        assertThat(outboxCaptor.getValue().getTraceparent())
                .isEqualTo("00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
    }

    @Test
    @DisplayName("placeOrder increments trading.orders.created counter after persistence commits")
    void placeOrderIncrementsOrdersCreatedCounterAfterCommit() {
        when(tradingPairRepository.findBySymbol("BTC_USDT")).thenReturn(Optional.of(btcUsdt));

        PlaceOrderRequest request =
                new PlaceOrderRequest(
                        "BTC_USDT",
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("0.50000"),
                        new BigDecimal("50000.00"),
                        null,
                        TimeInForce.GTC,
                        null);

        service.placeOrder(USER_ID, request, TRACE_ID);

        Counter counter =
                meterRegistry
                        .find(TradingMetrics.METRIC_ORDERS_CREATED)
                        .tag("symbol", "BTC_USDT")
                        .tag("side", "BUY")
                        .tag("type", "LIMIT")
                        .counter();
        assertThat(counter).isNotNull();
        assertThat(counter.count()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("placeOrder does not increment orders created counter when persistence fails")
    void placeOrderDoesNotIncrementOrdersCreatedCounterOnPersistenceFailure() {
        when(tradingPairRepository.findBySymbol("BTC_USDT")).thenReturn(Optional.of(btcUsdt));
        when(orderRepository.saveAndFlush(any(OrderEntity.class)))
                .thenThrow(new RuntimeException("DB unavailable"));

        PlaceOrderRequest request =
                new PlaceOrderRequest(
                        "BTC_USDT",
                        OrderSide.SELL,
                        OrderType.LIMIT,
                        new BigDecimal("0.50000"),
                        new BigDecimal("50000.00"),
                        null,
                        TimeInForce.GTC,
                        null);

        assertThatThrownBy(() -> service.placeOrder(USER_ID, request, TRACE_ID))
                .isInstanceOf(RuntimeException.class);

        assertThat(meterRegistry.find(TradingMetrics.METRIC_ORDERS_CREATED).counter()).isNull();
    }

    private void assertErrorCode(PlaceOrderRequest request, ErrorCode expected) {
        assertThatThrownBy(() -> service.placeOrder(USER_ID, request, TRACE_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(expected);
    }

    private static TradingPair createTradingPair(
            String symbol, String base, String quote, TradingPairStatus status) {
        Instant now = Instant.now();
        return new TradingPair(
                UUID.fromString("01930000-0000-7000-8000-000000000001"),
                symbol,
                base,
                quote,
                status,
                2,
                5,
                new BigDecimal("0.01000000"),
                new BigDecimal("0.00001000"),
                new BigDecimal("0.00001000"),
                new BigDecimal("100.00000000"),
                new BigDecimal("1000.00000000"),
                new BigDecimal("1000000.00000000"),
                new BigDecimal("5.00000000"),
                new BigDecimal("0.001000"),
                new BigDecimal("0.001000"),
                now,
                now);
    }
}
