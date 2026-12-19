package com.cryptoexchange.trading.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.exception.BusinessException;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.trading.config.LiquidityBotProperties;
import com.cryptoexchange.trading.domain.OrderEntity;
import com.cryptoexchange.trading.domain.TradingPair;
import com.cryptoexchange.trading.domain.TradingPairStatus;
import com.cryptoexchange.trading.dto.PlaceOrderRequest;
import com.cryptoexchange.trading.repository.OrderRepository;
import com.cryptoexchange.trading.repository.TradingPairRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class LiquiditySeederBotTest {

    private static final UUID BOT_USER_ID = UUID.fromString("01930000-0000-7000-8000-000000000099");

    @Mock private ReferencePriceProvider referencePriceProvider;
    @Mock private TradingPairRepository tradingPairRepository;
    @Mock private OrderRepository orderRepository;
    @Mock private OrderPlacementService orderPlacementService;
    @Mock private OrderCancellationService orderCancellationService;

    private SimpleMeterRegistry meterRegistry;

    @BeforeEach
    void setUp() {
        meterRegistry = new SimpleMeterRegistry();
    }

    private LiquiditySeederBot createBot(LiquidityBotProperties properties) {
        return new LiquiditySeederBot(
                properties,
                referencePriceProvider,
                tradingPairRepository,
                orderRepository,
                orderPlacementService,
                orderCancellationService,
                Optional.of(meterRegistry));
    }

    private static TradingPair btcPair() {
        Instant now = Instant.now();
        return new TradingPair(
                UUID.fromString("01930000-0000-7000-8000-000000000001"),
                "BTC_USDT",
                "BTC",
                "USDT",
                TradingPairStatus.TRADING,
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

    private static TradingPair solPair() {
        Instant now = Instant.now();
        return new TradingPair(
                UUID.fromString("01930000-0000-7000-8000-000000000003"),
                "SOL_USDT",
                "SOL",
                "USDT",
                TradingPairStatus.TRADING,
                2,
                3,
                new BigDecimal("0.01000000"),
                new BigDecimal("0.00100000"),
                new BigDecimal("0.00100000"),
                new BigDecimal("10000.00000000"),
                new BigDecimal("1.00000000"),
                new BigDecimal("10000.00000000"),
                new BigDecimal("5.00000000"),
                new BigDecimal("0.001000"),
                new BigDecimal("0.001000"),
                now,
                now);
    }

    private static OrderEntity activeOrder(UUID orderId, String symbol, OrderStatus status) {
        Instant now = Instant.now();
        return new OrderEntity(
                orderId,
                "bot-" + orderId,
                BOT_USER_ID,
                symbol,
                OrderSide.BUY,
                OrderType.LIMIT,
                TimeInForce.GTC,
                new BigDecimal("49500.00"),
                new BigDecimal("0.01"),
                null,
                status,
                now,
                now);
    }

    @Test
    void doesNothingWhenDisabled() {
        LiquidityBotProperties props =
                new LiquidityBotProperties(
                        false,
                        BOT_USER_ID,
                        3,
                        new BigDecimal("0.5"),
                        new BigDecimal("0.01"),
                        Map.of(),
                        5000L,
                        List.of());
        LiquiditySeederBot bot = createBot(props);

        bot.refreshLiquidity();

        verifyNoInteractions(
                referencePriceProvider,
                tradingPairRepository,
                orderRepository,
                orderPlacementService,
                orderCancellationService);
    }

    @Test
    void placesLayeredBuyAndSellLimitsAroundMidPriceSnappedToTickSize() {
        LiquidityBotProperties props =
                new LiquidityBotProperties(
                        true,
                        BOT_USER_ID,
                        3,
                        new BigDecimal("0.5"),
                        new BigDecimal("0.01"),
                        Map.of(),
                        5000L,
                        List.of("BTC_USDT"));
        LiquiditySeederBot bot = createBot(props);

        when(tradingPairRepository.findBySymbol("BTC_USDT")).thenReturn(Optional.of(btcPair()));
        when(referencePriceProvider.getReferencePrice(Symbol.of("BTC_USDT")))
                .thenReturn(new ReferencePriceSnapshot(new BigDecimal("50000.03"), Instant.now()));
        when(orderRepository.findByUserIdAndSymbolAndStatusIn(
                        eq(BOT_USER_ID), eq("BTC_USDT"), anyCollection()))
                .thenReturn(List.of());

        bot.refreshLiquidity();

        ArgumentCaptor<PlaceOrderRequest> requestCaptor =
                ArgumentCaptor.forClass(PlaceOrderRequest.class);
        verify(orderPlacementService, times(6))
                .placeOrder(eq(BOT_USER_ID), requestCaptor.capture(), anyString());

        List<PlaceOrderRequest> placed = requestCaptor.getAllValues();
        List<PlaceOrderRequest> buys =
                placed.stream().filter(r -> r.side() == OrderSide.BUY).toList();
        List<PlaceOrderRequest> sells =
                placed.stream().filter(r -> r.side() == OrderSide.SELL).toList();

        assertThat(buys).hasSize(3);
        assertThat(sells).hasSize(3);
        // 50000.03 * 0.995 = 49750.02985 -> FLOOR to 0.01 = 49750.02
        assertThat(buys.get(0).price()).isEqualByComparingTo("49750.02");
        assertThat(buys.get(1).price()).isEqualByComparingTo("49500.02");
        assertThat(buys.get(2).price()).isEqualByComparingTo("49250.02");
        // 50000.03 * 1.005 = 50250.03015 -> CEILING to 0.01 = 50250.04
        assertThat(sells.get(0).price()).isEqualByComparingTo("50250.04");
        assertThat(sells.get(1).price()).isEqualByComparingTo("50500.04");
        assertThat(sells.get(2).price()).isEqualByComparingTo("50750.04");

        assertThat(placed)
                .allSatisfy(
                        req -> {
                            assertThat(req.type()).isEqualTo(OrderType.LIMIT);
                            assertThat(req.timeInForce()).isEqualTo(TimeInForce.GTC);
                            assertThat(req.quantity()).isEqualByComparingTo("0.01");
                            assertThat(req.clientOrderId()).startsWith("bot-BTC_USDT-");
                        });
        assertThat(
                        meterRegistry
                                .counter(
                                        "trading.liquidity_bot.orders_placed",
                                        "symbol",
                                        "BTC_USDT",
                                        "side",
                                        "BUY")
                                .count())
                .isEqualTo(3.0);
        assertThat(
                        meterRegistry
                                .counter(
                                        "trading.liquidity_bot.orders_placed",
                                        "symbol",
                                        "BTC_USDT",
                                        "side",
                                        "SELL")
                                .count())
                .isEqualTo(3.0);
    }

    @Test
    void cancelsStaleNewAndPartiallyFilledOrdersWhileDeferringPendingNew() {
        LiquidityBotProperties props =
                new LiquidityBotProperties(
                        true,
                        BOT_USER_ID,
                        1,
                        new BigDecimal("0.5"),
                        new BigDecimal("0.01"),
                        Map.of(),
                        5000L,
                        List.of("BTC_USDT"));
        LiquiditySeederBot bot = createBot(props);

        UUID newOrderId = UUID.randomUUID();
        UUID partialOrderId = UUID.randomUUID();
        UUID pendingOrderId = UUID.randomUUID();
        when(tradingPairRepository.findBySymbol("BTC_USDT")).thenReturn(Optional.of(btcPair()));
        when(referencePriceProvider.getReferencePrice(Symbol.of("BTC_USDT")))
                .thenReturn(new ReferencePriceSnapshot(new BigDecimal("50000"), Instant.now()));
        when(orderRepository.findByUserIdAndSymbolAndStatusIn(
                        eq(BOT_USER_ID), eq("BTC_USDT"), anyCollection()))
                .thenReturn(
                        List.of(
                                activeOrder(newOrderId, "BTC_USDT", OrderStatus.NEW),
                                activeOrder(
                                        partialOrderId, "BTC_USDT", OrderStatus.PARTIALLY_FILLED),
                                activeOrder(pendingOrderId, "BTC_USDT", OrderStatus.PENDING_NEW)));

        doThrow(new BusinessException(ErrorCode.ORDER_ALREADY_TERMINATED, "Already terminated"))
                .when(orderCancellationService)
                .cancelOrder(eq(BOT_USER_ID), eq(partialOrderId), anyString());

        bot.refreshLiquidity();

        verify(orderCancellationService).cancelOrder(eq(BOT_USER_ID), eq(newOrderId), anyString());
        verify(orderCancellationService)
                .cancelOrder(eq(BOT_USER_ID), eq(partialOrderId), anyString());
        verify(orderCancellationService, never())
                .cancelOrder(eq(BOT_USER_ID), eq(pendingOrderId), anyString());
        verify(orderPlacementService, never())
                .placeOrder(eq(BOT_USER_ID), any(PlaceOrderRequest.class), anyString());
    }

    @Test
    void cancelsStaleOrdersAndPlacesNewLayersWhenNoPendingNewOrdersExist() {
        LiquidityBotProperties props =
                new LiquidityBotProperties(
                        true,
                        BOT_USER_ID,
                        1,
                        new BigDecimal("0.5"),
                        new BigDecimal("0.01"),
                        Map.of(),
                        5000L,
                        List.of("BTC_USDT"));
        LiquiditySeederBot bot = createBot(props);

        UUID newOrderId = UUID.randomUUID();
        when(tradingPairRepository.findBySymbol("BTC_USDT")).thenReturn(Optional.of(btcPair()));
        when(referencePriceProvider.getReferencePrice(Symbol.of("BTC_USDT")))
                .thenReturn(new ReferencePriceSnapshot(new BigDecimal("50000"), Instant.now()));
        when(orderRepository.findByUserIdAndSymbolAndStatusIn(
                        eq(BOT_USER_ID), eq("BTC_USDT"), anyCollection()))
                .thenReturn(List.of(activeOrder(newOrderId, "BTC_USDT", OrderStatus.NEW)));

        bot.refreshLiquidity();

        verify(orderCancellationService).cancelOrder(eq(BOT_USER_ID), eq(newOrderId), anyString());
        verify(orderPlacementService, times(2))
                .placeOrder(eq(BOT_USER_ID), any(PlaceOrderRequest.class), anyString());
    }

    @Test
    void skipsSymbolWithUnavailableReferencePriceAndContinuesOtherSymbols() {
        LiquidityBotProperties props =
                new LiquidityBotProperties(
                        true,
                        BOT_USER_ID,
                        1,
                        new BigDecimal("0.5"),
                        new BigDecimal("0.01"),
                        Map.of("SOL_USDT", new BigDecimal("0.1")),
                        5000L,
                        List.of());
        LiquiditySeederBot bot = createBot(props);

        when(tradingPairRepository.findByStatusOrderBySymbolAsc(TradingPairStatus.TRADING))
                .thenReturn(List.of(btcPair(), solPair()));
        when(referencePriceProvider.getReferencePrice(Symbol.of("BTC_USDT")))
                .thenThrow(
                        new BusinessException(
                                ErrorCode.SERVICE_UNAVAILABLE, "Reference price missing"));
        when(referencePriceProvider.getReferencePrice(Symbol.of("SOL_USDT")))
                .thenReturn(new ReferencePriceSnapshot(new BigDecimal("150.00"), Instant.now()));
        when(orderRepository.findByUserIdAndSymbolAndStatusIn(
                        eq(BOT_USER_ID), eq("SOL_USDT"), anyCollection()))
                .thenReturn(List.of());

        bot.refreshLiquidity();

        verify(orderRepository, never())
                .findByUserIdAndSymbolAndStatusIn(eq(BOT_USER_ID), eq("BTC_USDT"), anyCollection());
        ArgumentCaptor<PlaceOrderRequest> requestCaptor =
                ArgumentCaptor.forClass(PlaceOrderRequest.class);
        verify(orderPlacementService, times(2))
                .placeOrder(eq(BOT_USER_ID), requestCaptor.capture(), anyString());
        assertThat(requestCaptor.getAllValues())
                .allSatisfy(
                        req -> {
                            assertThat(req.symbol()).isEqualTo("SOL_USDT");
                            assertThat(req.quantity()).isEqualByComparingTo("0.1");
                        });
    }
}
