package com.cryptoexchange.trading.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.event.OrderTriggeredEvent;
import com.cryptoexchange.common.event.TradeExecutedEvent;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.common.util.FixedPoint;
import com.cryptoexchange.trading.orderbook.Order;
import com.cryptoexchange.trading.orderbook.OrderBook;
import com.cryptoexchange.trading.orderbook.StopOrderBook;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class MatchingEngineTest {

    private static final Symbol SYMBOL = Symbol.of("BTC_USDT");
    private OrderBook orderBook;
    private MatchingEngine engine;

    @BeforeEach
    void setUp() {
        orderBook = new OrderBook(SYMBOL);
        engine = new MatchingEngine(SYMBOL, orderBook, 100L);
    }

    private Order createOrder(
            long orderId,
            UUID userId,
            OrderSide side,
            long price,
            long quantity,
            TimeInForce tif,
            OrderStatus status,
            long timestamp) {
        return new Order(
                orderId,
                UUID.randomUUID(),
                userId,
                SYMBOL,
                side,
                OrderType.LIMIT,
                tif,
                price,
                quantity,
                status,
                timestamp);
    }

    private Order createRestingAsk(
            long orderId, UUID userId, long price, long quantity, long timestamp) {
        Order order =
                createOrder(
                        orderId,
                        userId,
                        OrderSide.SELL,
                        price,
                        quantity,
                        TimeInForce.GTC,
                        OrderStatus.NEW,
                        timestamp);
        orderBook.addRestingOrder(order);
        return order;
    }

    private Order createRestingBid(
            long orderId, UUID userId, long price, long quantity, long timestamp) {
        Order order =
                createOrder(
                        orderId,
                        userId,
                        OrderSide.BUY,
                        price,
                        quantity,
                        TimeInForce.GTC,
                        OrderStatus.NEW,
                        timestamp);
        orderBook.addRestingOrder(order);
        return order;
    }

    @Nested
    @DisplayName("constructor and configuration")
    class ConstructorTests {

        @Test
        @DisplayName("constructor validates symbol and parameters")
        void constructorValidations() {
            assertThatThrownBy(() -> new MatchingEngine(null, orderBook))
                    .isInstanceOf(NullPointerException.class);
            assertThatThrownBy(() -> new MatchingEngine(SYMBOL, null))
                    .isInstanceOf(NullPointerException.class);

            OrderBook ethBook = new OrderBook(Symbol.of("ETH_USDT"));
            assertThatThrownBy(() -> new MatchingEngine(SYMBOL, ethBook))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("does not match engine symbol");

            assertThatThrownBy(() -> new MatchingEngine(SYMBOL, orderBook, -1L))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("initialTradeSequence must not be negative");

            MatchingEngine defaultEngine = new MatchingEngine(SYMBOL, orderBook);
            assertThat(defaultEngine.getTradeSequence()).isEqualTo(0L);
            assertThat(defaultEngine.getSymbol()).isEqualTo(SYMBOL);
            assertThat(defaultEngine.getOrderBook()).isSameAs(orderBook);
            assertThat(defaultEngine.getSlippageBps())
                    .isEqualTo(MatchingEngine.DEFAULT_SLIPPAGE_BPS);

            MatchingEngine customCollarEngine = new MatchingEngine(SYMBOL, orderBook, 0L, 1000L);
            assertThat(customCollarEngine.getSlippageBps()).isEqualTo(1000L);

            assertThatThrownBy(() -> new MatchingEngine(SYMBOL, orderBook, 0L, 0L))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("slippageBps must be between 1 and 5000");

            assertThatThrownBy(() -> new MatchingEngine(SYMBOL, orderBook, 0L, 5001L))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("slippageBps must be between 1 and 5000");
        }
    }

    @Nested
    @DisplayName("price and time priority matching")
    class PriorityMatchingTests {

        @Test
        @DisplayName("crossing buy limit matches at maker's ask price")
        void buyCrossesRestingAskMatchesAtMakerPrice() {
            UUID makerUser = UUID.randomUUID();
            UUID takerUser = UUID.randomUUID();

            long askPrice = 60_000 * FixedPoint.SCALE;
            long bidPrice = 62_000 * FixedPoint.SCALE; // Taker is willing to pay up to 62k
            long quantity = FixedPoint.SCALE; // 1 BTC

            Order makerAsk = createRestingAsk(1L, makerUser, askPrice, quantity, 100L);

            Order takerBid =
                    createOrder(
                            2L,
                            takerUser,
                            OrderSide.BUY,
                            bidPrice,
                            quantity,
                            TimeInForce.GTC,
                            OrderStatus.NEW,
                            200L);

            MatchResult result = engine.processOrder(takerBid);

            assertThat(result.trades()).hasSize(1);
            assertThat(result.restedOnBook()).isFalse();
            assertThat(result.cancelledMakers()).isEmpty();

            TradeExecutedEvent trade = result.trades().get(0);
            assertThat(trade.tradeSequence()).isEqualTo(101L);
            assertThat(trade.price())
                    .isEqualTo(FixedPoint.toBigDecimal(askPrice)); // Maker's price: 60k
            assertThat(trade.quantity()).isEqualTo(FixedPoint.toBigDecimal(quantity));

            // Maker status
            assertThat(makerAsk.getStatus()).isEqualTo(OrderStatus.FILLED);
            assertThat(makerAsk.getRemainingQuantity()).isEqualTo(0L);
            assertThat(makerAsk.getFilledQuantity()).isEqualTo(quantity);

            // Taker status
            assertThat(takerBid.getStatus()).isEqualTo(OrderStatus.FILLED);
            assertThat(takerBid.getRemainingQuantity()).isEqualTo(0L);
            assertThat(takerBid.getFilledQuantity()).isEqualTo(quantity);

            // Order book is now empty
            assertThat(orderBook.totalOrdersCount()).isEqualTo(0);
            assertThat(orderBook.getTotalAskVolume()).isEqualTo(0L);
            assertThat(orderBook.getTotalBidVolume()).isEqualTo(0L);
        }

        @Test
        @DisplayName("price priority: lower ask matches before higher ask")
        void pricePriorityLowerAskMatchesFirst() {
            UUID maker1 = UUID.randomUUID();
            UUID maker2 = UUID.randomUUID();
            UUID taker = UUID.randomUUID();

            Order askExpensive =
                    createRestingAsk(1L, maker1, 62_000 * FixedPoint.SCALE, FixedPoint.SCALE, 100L);
            Order askCheap =
                    createRestingAsk(2L, maker2, 60_000 * FixedPoint.SCALE, FixedPoint.SCALE, 200L);

            Order takerBuy =
                    createOrder(
                            3L,
                            taker,
                            OrderSide.BUY,
                            65_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE,
                            TimeInForce.GTC,
                            OrderStatus.NEW,
                            300L);

            MatchResult result = engine.processOrder(takerBuy);

            assertThat(result.trades()).hasSize(1);
            TradeExecutedEvent trade = result.trades().get(0);
            assertThat(trade.price()).isEqualTo(FixedPoint.toBigDecimal(60_000 * FixedPoint.SCALE));
            assertThat(askCheap.getStatus()).isEqualTo(OrderStatus.FILLED);
            assertThat(askExpensive.getStatus()).isEqualTo(OrderStatus.NEW);
            assertThat(orderBook.totalOrdersCount()).isEqualTo(1);
            assertThat(orderBook.getBestAsk()).isEqualTo(62_000 * FixedPoint.SCALE);
        }

        @Test
        @DisplayName("time priority: same price level matches FIFO")
        void timePrioritySamePriceMatchesFIFO() {
            UUID maker1 = UUID.randomUUID();
            UUID maker2 = UUID.randomUUID();
            UUID taker = UUID.randomUUID();

            long price = 60_000 * FixedPoint.SCALE;
            Order ask1 = createRestingAsk(1L, maker1, price, FixedPoint.SCALE, 100L);
            Order ask2 = createRestingAsk(2L, maker2, price, FixedPoint.SCALE, 200L);

            Order takerBuy =
                    createOrder(
                            3L,
                            taker,
                            OrderSide.BUY,
                            price,
                            FixedPoint.SCALE,
                            TimeInForce.GTC,
                            OrderStatus.NEW,
                            300L);

            MatchResult result = engine.processOrder(takerBuy);

            assertThat(result.trades()).hasSize(1);
            assertThat(ask1.getStatus()).isEqualTo(OrderStatus.FILLED);
            assertThat(ask2.getStatus()).isEqualTo(OrderStatus.NEW);
            assertThat(orderBook.totalOrdersCount()).isEqualTo(1);
            assertThat(orderBook.peekBestMaker(OrderSide.BUY)).isSameAs(ask2);
        }
    }

    @Nested
    @DisplayName("partial fills and remaining volume")
    class PartialFillTests {

        @Test
        @DisplayName("maker partial fill remains on book as PARTIALLY_FILLED at head")
        void makerPartialFillRemainsAtHead() {
            UUID maker = UUID.randomUUID();
            UUID taker = UUID.randomUUID();

            long askPrice = 60_000 * FixedPoint.SCALE;
            long makerQty = 2 * FixedPoint.SCALE;
            long takerQty = FixedPoint.SCALE / 2; // 0.5 BTC

            Order restingAsk = createRestingAsk(1L, maker, askPrice, makerQty, 100L);
            Order takerBuy =
                    createOrder(
                            2L,
                            taker,
                            OrderSide.BUY,
                            askPrice,
                            takerQty,
                            TimeInForce.GTC,
                            OrderStatus.NEW,
                            200L);

            MatchResult result = engine.processOrder(takerBuy);

            assertThat(result.trades()).hasSize(1);
            assertThat(takerBuy.getStatus()).isEqualTo(OrderStatus.FILLED);
            assertThat(restingAsk.getStatus()).isEqualTo(OrderStatus.PARTIALLY_FILLED);
            assertThat(restingAsk.getRemainingQuantity())
                    .isEqualTo(FixedPoint.SCALE + FixedPoint.SCALE / 2);
            assertThat(restingAsk.getFilledQuantity()).isEqualTo(takerQty);

            // Resting ask is still on the book as head
            assertThat(orderBook.totalOrdersCount()).isEqualTo(1);
            assertThat(orderBook.getTotalAskVolume())
                    .isEqualTo(FixedPoint.SCALE + FixedPoint.SCALE / 2);
            assertThat(orderBook.peekBestMaker(OrderSide.BUY)).isSameAs(restingAsk);
        }

        @Test
        @DisplayName(
                "taker partial fill GTC sweeps available liquidity and rests remaining on book")
        void takerPartialFillGtcRestsOnBook() {
            UUID maker = UUID.randomUUID();
            UUID taker = UUID.randomUUID();

            long askPrice = 60_000 * FixedPoint.SCALE;
            long makerQty = FixedPoint.SCALE;
            long takerQty = 3 * FixedPoint.SCALE; // wants 3 BTC, only 1 available

            Order restingAsk = createRestingAsk(1L, maker, askPrice, makerQty, 100L);
            Order takerBuy =
                    createOrder(
                            2L,
                            taker,
                            OrderSide.BUY,
                            askPrice,
                            takerQty,
                            TimeInForce.GTC,
                            OrderStatus.PENDING_NEW,
                            200L);

            MatchResult result = engine.processOrder(takerBuy);

            assertThat(result.trades()).hasSize(1);
            assertThat(result.restedOnBook()).isTrue();
            assertThat(restingAsk.getStatus()).isEqualTo(OrderStatus.FILLED);

            assertThat(takerBuy.getStatus()).isEqualTo(OrderStatus.PARTIALLY_FILLED);
            assertThat(takerBuy.getFilledQuantity()).isEqualTo(FixedPoint.SCALE);
            assertThat(takerBuy.getRemainingQuantity()).isEqualTo(2 * FixedPoint.SCALE);

            // Taker is now resting on the bid side
            assertThat(orderBook.totalOrdersCount()).isEqualTo(1);
            assertThat(orderBook.getBestBid()).isEqualTo(askPrice);
            assertThat(orderBook.getTotalBidVolume()).isEqualTo(2 * FixedPoint.SCALE);
            assertThat(orderBook.getOrder(2L)).isSameAs(takerBuy);
        }

        @Test
        @DisplayName("taker partial fill IOC cancels unfilled remainder without resting on book")
        void takerPartialFillIocCancelsRemainder() {
            UUID maker = UUID.randomUUID();
            UUID taker = UUID.randomUUID();

            long askPrice = 60_000 * FixedPoint.SCALE;
            long makerQty = FixedPoint.SCALE;
            long takerQty = 3 * FixedPoint.SCALE;

            createRestingAsk(1L, maker, askPrice, makerQty, 100L);
            Order takerBuy =
                    createOrder(
                            2L,
                            taker,
                            OrderSide.BUY,
                            askPrice,
                            takerQty,
                            TimeInForce.IOC,
                            OrderStatus.NEW,
                            200L);

            MatchResult result = engine.processOrder(takerBuy);

            assertThat(result.trades()).hasSize(1);
            assertThat(result.restedOnBook()).isFalse();
            assertThat(takerBuy.getStatus()).isEqualTo(OrderStatus.EXPIRED);
            assertThat(takerBuy.getFilledQuantity()).isEqualTo(FixedPoint.SCALE);
            assertThat(takerBuy.getRemainingQuantity()).isEqualTo(2 * FixedPoint.SCALE);
            assertThat(orderBook.totalOrdersCount()).isEqualTo(0);
        }
    }

    @Nested
    @DisplayName("fee calculation and price improvement")
    class FeeAndPriceImprovementTests {

        @Test
        @DisplayName("0.1% ceiling fee calculates correctly for buyer (base) and seller (quote)")
        void feeCalculationStandard() {
            UUID maker = UUID.randomUUID();
            UUID taker = UUID.randomUUID();

            long price = 60_000 * FixedPoint.SCALE;
            long quantity = FixedPoint.SCALE; // 1 BTC

            createRestingAsk(1L, maker, price, quantity, 100L);
            Order takerBuy =
                    createOrder(
                            2L,
                            taker,
                            OrderSide.BUY,
                            price,
                            quantity,
                            TimeInForce.GTC,
                            OrderStatus.NEW,
                            200L);

            MatchResult result = engine.processOrder(takerBuy);
            TradeExecutedEvent trade = result.trades().get(0);

            // Buyer (Taker) receives 1 BTC -> Fee = 1 BTC * 0.001 = 0.00100000 BTC
            assertThat(trade.taker().fee()).isEqualTo(new BigDecimal("0.00100000"));
            assertThat(trade.taker().feeAsset().code()).isEqualTo("BTC");

            // Seller (Maker) receives 60,000 USDT -> Fee = 60,000 * 0.001 = 60.00000000 USDT
            assertThat(trade.maker().fee()).isEqualTo(new BigDecimal("60.00000000"));
            assertThat(trade.maker().feeAsset().code()).isEqualTo("USDT");
        }

        @Test
        @DisplayName("ceiling rounding prevents zero fee on small dust trades")
        void ceilingFeePreventsZeroFeeOnDustTrades() {
            UUID maker = UUID.randomUUID();
            UUID taker = UUID.randomUUID();

            long price = 10_000 * FixedPoint.SCALE;
            long dustQty = 500L; // 500 satoshis (0.00000500 BTC)

            createRestingAsk(1L, maker, price, dustQty, 100L);
            Order takerBuy =
                    createOrder(
                            2L,
                            taker,
                            OrderSide.BUY,
                            price,
                            dustQty,
                            TimeInForce.GTC,
                            OrderStatus.NEW,
                            200L);

            MatchResult result = engine.processOrder(takerBuy);
            TradeExecutedEvent trade = result.trades().get(0);

            // 500 satoshis / 1000 = 0 in integer division, but ceiling mode gives 1 satoshi:
            // 0.00000001
            assertThat(trade.taker().fee()).isEqualTo(new BigDecimal("0.00000001"));
            assertThat(trade.maker().fee()).isGreaterThan(BigDecimal.ZERO);
        }

        @Test
        @DisplayName("buyer price improvement calculates excess quote amount to release")
        void buyerPriceImprovementReleasesExcessQuote() {
            UUID maker = UUID.randomUUID();
            UUID taker = UUID.randomUUID();

            long makerAskPrice = 58_000 * FixedPoint.SCALE;
            long takerLimitPrice = 60_000 * FixedPoint.SCALE;
            long quantity = 2 * FixedPoint.SCALE; // 2 BTC

            createRestingAsk(1L, maker, makerAskPrice, quantity, 100L);
            Order takerBuy =
                    createOrder(
                            2L,
                            taker,
                            OrderSide.BUY,
                            takerLimitPrice,
                            quantity,
                            TimeInForce.GTC,
                            OrderStatus.NEW,
                            200L);

            MatchResult result = engine.processOrder(takerBuy);
            TradeExecutedEvent trade = result.trades().get(0);

            // Price delta: 60k - 58k = 2,000 USDT per BTC.
            // For 2 BTC: 4,000.00000000 USDT released quote amount
            assertThat(trade.taker().releasedQuoteAmount())
                    .isEqualTo(new BigDecimal("4000.00000000"));
            assertThat(trade.maker().releasedQuoteAmount()).isNull();
        }

        @Test
        @DisplayName("seller taker gets no released quote amount")
        void sellerTakerGetsNullReleasedQuoteAmount() {
            UUID maker = UUID.randomUUID();
            UUID taker = UUID.randomUUID();

            long makerBidPrice = 62_000 * FixedPoint.SCALE;
            long takerSellPrice = 60_000 * FixedPoint.SCALE;
            long quantity = FixedPoint.SCALE;

            createRestingBid(1L, maker, makerBidPrice, quantity, 100L);
            Order takerSell =
                    createOrder(
                            2L,
                            taker,
                            OrderSide.SELL,
                            takerSellPrice,
                            quantity,
                            TimeInForce.GTC,
                            OrderStatus.NEW,
                            200L);

            MatchResult result = engine.processOrder(takerSell);
            TradeExecutedEvent trade = result.trades().get(0);

            assertThat(trade.price()).isEqualTo(FixedPoint.toBigDecimal(makerBidPrice));
            assertThat(trade.taker().releasedQuoteAmount()).isNull();
        }
    }

    @Nested
    @DisplayName("Self-Trade Prevention (STP)")
    class SelfTradePreventionTests {

        @Test
        @DisplayName(
                "CANCEL_MAKER cancels resting order of same user and continues matching next maker")
        void selfTradePreventionCancelsMakerAndMatchesNext() {
            UUID userA = UUID.randomUUID();
            UUID userB = UUID.randomUUID();

            long price = 60_000 * FixedPoint.SCALE;
            Order ownMakerAsk = createRestingAsk(1L, userA, price, FixedPoint.SCALE, 100L);
            Order otherMakerAsk = createRestingAsk(2L, userB, price, FixedPoint.SCALE, 200L);

            Order takerBuy =
                    createOrder(
                            3L,
                            userA,
                            OrderSide.BUY,
                            price,
                            FixedPoint.SCALE,
                            TimeInForce.GTC,
                            OrderStatus.NEW,
                            300L);

            MatchResult result = engine.processOrder(takerBuy);

            // Own maker was cancelled
            assertThat(result.cancelledMakers()).containsExactly(ownMakerAsk);
            assertThat(ownMakerAsk.getStatus()).isEqualTo(OrderStatus.CANCELLED);

            // Taker matched with other maker
            assertThat(result.trades()).hasSize(1);
            TradeExecutedEvent trade = result.trades().get(0);
            assertThat(trade.maker().userId()).isEqualTo(userB);
            assertThat(trade.taker().userId()).isEqualTo(userA);
            assertThat(otherMakerAsk.getStatus()).isEqualTo(OrderStatus.FILLED);
            assertThat(takerBuy.getStatus()).isEqualTo(OrderStatus.FILLED);
        }
    }

    @Nested
    @DisplayName("edge cases and validations")
    class EdgeCaseAndValidationTests {

        @Test
        @DisplayName("processOrder validates input parameters")
        void processOrderValidations() {
            assertThatThrownBy(() -> engine.processOrder(null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("takerOrder must not be null");

            Order foreignOrder =
                    new Order(
                            1L,
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            Symbol.of("ETH_USDT"),
                            OrderSide.BUY,
                            2000L,
                            100L,
                            100L);
            assertThatThrownBy(() -> engine.processOrder(foreignOrder))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("does not match engine symbol");

            Order filledOrder =
                    createOrder(
                            2L,
                            UUID.randomUUID(),
                            OrderSide.BUY,
                            60_000L,
                            100L,
                            TimeInForce.GTC,
                            OrderStatus.FILLED,
                            100L);
            assertThatThrownBy(() -> engine.processOrder(filledOrder))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Incoming order must have PENDING_NEW or NEW status");
        }

        @Test
        @DisplayName("non-crossing limit order rests on book without matches")
        void nonCrossingLimitOrderRestsWithoutMatches() {
            createRestingAsk(
                    1L, UUID.randomUUID(), 62_000 * FixedPoint.SCALE, FixedPoint.SCALE, 100L);

            Order takerBuy =
                    createOrder(
                            2L,
                            UUID.randomUUID(),
                            OrderSide.BUY,
                            60_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE,
                            TimeInForce.GTC,
                            OrderStatus.NEW,
                            200L);

            MatchResult result = engine.processOrder(takerBuy);

            assertThat(result.trades()).isEmpty();
            assertThat(result.restedOnBook()).isTrue();
            assertThat(takerBuy.getStatus()).isEqualTo(OrderStatus.NEW);
            assertThat(orderBook.totalOrdersCount()).isEqualTo(2);
            assertThat(orderBook.getBestBid()).isEqualTo(60_000 * FixedPoint.SCALE);
            assertThat(orderBook.getBestAsk()).isEqualTo(62_000 * FixedPoint.SCALE);
        }
    }

    @Nested
    @DisplayName("time in force policies (IOC and FOK)")
    class TimeInForceTests {

        @Test
        @DisplayName("IOC with full liquidity fully fills with FILLED status without resting")
        void takerIocFullFill() {
            UUID maker = UUID.randomUUID();
            UUID taker = UUID.randomUUID();
            long price = 60_000 * FixedPoint.SCALE;
            long qty = 2 * FixedPoint.SCALE;

            createRestingAsk(1L, maker, price, qty, 100L);
            Order takerBuy =
                    createOrder(
                            2L,
                            taker,
                            OrderSide.BUY,
                            price,
                            qty,
                            TimeInForce.IOC,
                            OrderStatus.NEW,
                            200L);

            MatchResult result = engine.processOrder(takerBuy);

            assertThat(result.trades()).hasSize(1);
            assertThat(result.restedOnBook()).isFalse();
            assertThat(takerBuy.getStatus()).isEqualTo(OrderStatus.FILLED);
            assertThat(takerBuy.getFilledQuantity()).isEqualTo(qty);
            assertThat(takerBuy.getRemainingQuantity()).isEqualTo(0L);
            assertThat(orderBook.totalOrdersCount()).isEqualTo(0);
        }

        @Test
        @DisplayName("IOC with empty book expires with 0 trades and untouched remainder")
        void takerIocZeroFillEmptyBook() {
            UUID taker = UUID.randomUUID();
            long price = 60_000 * FixedPoint.SCALE;
            long qty = FixedPoint.SCALE;

            Order takerBuy =
                    createOrder(
                            1L,
                            taker,
                            OrderSide.BUY,
                            price,
                            qty,
                            TimeInForce.IOC,
                            OrderStatus.NEW,
                            100L);

            MatchResult result = engine.processOrder(takerBuy);

            assertThat(result.trades()).isEmpty();
            assertThat(result.cancelledMakers()).isEmpty();
            assertThat(result.restedOnBook()).isFalse();
            assertThat(takerBuy.getStatus()).isEqualTo(OrderStatus.EXPIRED);
            assertThat(takerBuy.getFilledQuantity()).isEqualTo(0L);
            assertThat(takerBuy.getRemainingQuantity()).isEqualTo(qty);
            assertThat(orderBook.totalOrdersCount()).isEqualTo(0);
        }

        @Test
        @DisplayName("IOC with price mismatch expires with 0 trades without resting on book")
        void takerIocZeroFillPriceMismatched() {
            UUID maker = UUID.randomUUID();
            UUID taker = UUID.randomUUID();

            createRestingAsk(1L, maker, 62_000 * FixedPoint.SCALE, FixedPoint.SCALE, 100L);
            Order takerBuy =
                    createOrder(
                            2L,
                            taker,
                            OrderSide.BUY,
                            60_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE,
                            TimeInForce.IOC,
                            OrderStatus.NEW,
                            200L);

            MatchResult result = engine.processOrder(takerBuy);

            assertThat(result.trades()).isEmpty();
            assertThat(result.restedOnBook()).isFalse();
            assertThat(takerBuy.getStatus()).isEqualTo(OrderStatus.EXPIRED);
            assertThat(takerBuy.getFilledQuantity()).isEqualTo(0L);
            assertThat(takerBuy.getRemainingQuantity()).isEqualTo(FixedPoint.SCALE);
            assertThat(orderBook.totalOrdersCount()).isEqualTo(1);
        }

        @Test
        @DisplayName("IOC cancels maker on STP and matches remaining liquidity, remainder expires")
        void takerIocWithStp() {
            UUID sameUser = UUID.randomUUID();
            UUID otherUser = UUID.randomUUID();
            long price = 60_000 * FixedPoint.SCALE;

            createRestingAsk(1L, sameUser, price, FixedPoint.SCALE, 100L);
            createRestingAsk(2L, otherUser, price, 2 * FixedPoint.SCALE, 200L);

            Order takerBuy =
                    createOrder(
                            3L,
                            sameUser,
                            OrderSide.BUY,
                            price,
                            4 * FixedPoint.SCALE,
                            TimeInForce.IOC,
                            OrderStatus.NEW,
                            300L);

            MatchResult result = engine.processOrder(takerBuy);

            assertThat(result.cancelledMakers()).hasSize(1);
            assertThat(result.cancelledMakers().get(0).getOrderId()).isEqualTo(1L);
            assertThat(result.trades()).hasSize(1);
            assertThat(result.trades().get(0).quantity()).isEqualByComparingTo("2.00000000");
            assertThat(result.restedOnBook()).isFalse();
            assertThat(takerBuy.getStatus()).isEqualTo(OrderStatus.EXPIRED);
            assertThat(takerBuy.getFilledQuantity()).isEqualTo(2 * FixedPoint.SCALE);
            assertThat(takerBuy.getRemainingQuantity()).isEqualTo(2 * FixedPoint.SCALE);
            assertThat(orderBook.totalOrdersCount()).isEqualTo(0);
        }

        @Test
        @DisplayName("FOK with sufficient liquidity on single level fully fills")
        void takerFokFullFillSingleLevel() {
            UUID maker = UUID.randomUUID();
            UUID taker = UUID.randomUUID();
            long price = 60_000 * FixedPoint.SCALE;

            createRestingAsk(1L, maker, price, 5 * FixedPoint.SCALE, 100L);
            Order takerBuy =
                    createOrder(
                            2L,
                            taker,
                            OrderSide.BUY,
                            price,
                            3 * FixedPoint.SCALE,
                            TimeInForce.FOK,
                            OrderStatus.NEW,
                            200L);

            MatchResult result = engine.processOrder(takerBuy);

            assertThat(result.trades()).hasSize(1);
            assertThat(result.restedOnBook()).isFalse();
            assertThat(takerBuy.getStatus()).isEqualTo(OrderStatus.FILLED);
            assertThat(takerBuy.getFilledQuantity()).isEqualTo(3 * FixedPoint.SCALE);
            assertThat(takerBuy.getRemainingQuantity()).isEqualTo(0L);

            Order remainingMaker = orderBook.getOrder(1L);
            assertThat(remainingMaker.getRemainingQuantity()).isEqualTo(2 * FixedPoint.SCALE);
            assertThat(remainingMaker.getStatus()).isEqualTo(OrderStatus.PARTIALLY_FILLED);
        }

        @Test
        @DisplayName(
                "FOK with multi-level crossing liquidity sweeps all levels and fills with price improvement")
        void takerFokFullFillMultiLevel() {
            UUID maker1 = UUID.randomUUID();
            UUID maker2 = UUID.randomUUID();
            UUID maker3 = UUID.randomUUID();
            UUID taker = UUID.randomUUID();

            createRestingAsk(1L, maker1, 59_000 * FixedPoint.SCALE, 2 * FixedPoint.SCALE, 100L);
            createRestingAsk(2L, maker2, 60_000 * FixedPoint.SCALE, 3 * FixedPoint.SCALE, 200L);
            createRestingAsk(3L, maker3, 61_000 * FixedPoint.SCALE, 4 * FixedPoint.SCALE, 300L);

            Order takerBuy =
                    createOrder(
                            4L,
                            taker,
                            OrderSide.BUY,
                            61_000 * FixedPoint.SCALE,
                            7 * FixedPoint.SCALE,
                            TimeInForce.FOK,
                            OrderStatus.NEW,
                            400L);

            MatchResult result = engine.processOrder(takerBuy);

            assertThat(result.trades()).hasSize(3);
            assertThat(result.restedOnBook()).isFalse();
            assertThat(takerBuy.getStatus()).isEqualTo(OrderStatus.FILLED);
            assertThat(takerBuy.getFilledQuantity()).isEqualTo(7 * FixedPoint.SCALE);
            assertThat(takerBuy.getRemainingQuantity()).isEqualTo(0L);

            // Verify price improvement on cheaper levels
            TradeExecutedEvent trade1 = result.trades().get(0);
            assertThat(trade1.price()).isEqualByComparingTo("59000.00000000");
            assertThat(trade1.taker().releasedQuoteAmount()).isNotNull();

            TradeExecutedEvent trade2 = result.trades().get(1);
            assertThat(trade2.price()).isEqualByComparingTo("60000.00000000");
            assertThat(trade2.taker().releasedQuoteAmount()).isNotNull();

            Order ask3 = orderBook.getOrder(3L);
            assertThat(ask3.getRemainingQuantity()).isEqualTo(2 * FixedPoint.SCALE);
            assertThat(orderBook.totalOrdersCount()).isEqualTo(1);
        }

        @Test
        @DisplayName("FOK with insufficient liquidity is REJECTED with 0 trades and book untouched")
        void takerFokInsufficientLiquidityRejectsWithoutTrades() {
            UUID maker = UUID.randomUUID();
            UUID taker = UUID.randomUUID();
            long price = 60_000 * FixedPoint.SCALE;

            createRestingAsk(1L, maker, price, 2 * FixedPoint.SCALE, 100L);
            Order takerBuy =
                    createOrder(
                            2L,
                            taker,
                            OrderSide.BUY,
                            price,
                            5 * FixedPoint.SCALE,
                            TimeInForce.FOK,
                            OrderStatus.NEW,
                            200L);

            MatchResult result = engine.processOrder(takerBuy);

            assertThat(result.trades()).isEmpty();
            assertThat(result.cancelledMakers()).isEmpty();
            assertThat(result.restedOnBook()).isFalse();
            assertThat(takerBuy.getStatus()).isEqualTo(OrderStatus.REJECTED);
            assertThat(takerBuy.getFilledQuantity()).isEqualTo(0L);
            assertThat(takerBuy.getRemainingQuantity()).isEqualTo(5 * FixedPoint.SCALE);

            // Maker on book remains untouched
            Order restingMaker = orderBook.getOrder(1L);
            assertThat(restingMaker.getRemainingQuantity()).isEqualTo(2 * FixedPoint.SCALE);
            assertThat(restingMaker.getStatus()).isEqualTo(OrderStatus.NEW);
            assertThat(orderBook.totalOrdersCount()).isEqualTo(1);
        }

        @Test
        @DisplayName("FOK on empty book is REJECTED immediately")
        void takerFokEmptyBookRejects() {
            UUID taker = UUID.randomUUID();
            Order takerBuy =
                    createOrder(
                            1L,
                            taker,
                            OrderSide.BUY,
                            60_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE,
                            TimeInForce.FOK,
                            OrderStatus.NEW,
                            100L);

            MatchResult result = engine.processOrder(takerBuy);

            assertThat(result.trades()).isEmpty();
            assertThat(result.restedOnBook()).isFalse();
            assertThat(takerBuy.getStatus()).isEqualTo(OrderStatus.REJECTED);
            assertThat(takerBuy.getFilledQuantity()).isEqualTo(0L);
            assertThat(takerBuy.getRemainingQuantity()).isEqualTo(FixedPoint.SCALE);
        }

        @Test
        @DisplayName(
                "FOK with same-user makers excludes self-maker: if total non-self is insufficient, REJECTS and leaves self-maker untouched")
        void takerFokWithSelfMakersInsufficientLiquidity() {
            UUID userA = UUID.randomUUID();
            UUID userB = UUID.randomUUID();
            long price = 60_000 * FixedPoint.SCALE;

            createRestingAsk(1L, userA, price, 3 * FixedPoint.SCALE, 100L);
            createRestingAsk(2L, userB, price, 2 * FixedPoint.SCALE, 200L);

            // User A requests 4 BTC. Total on book is 5 BTC, but non-self is only 2 BTC ->
            // Insufficient!
            Order takerBuy =
                    createOrder(
                            3L,
                            userA,
                            OrderSide.BUY,
                            price,
                            4 * FixedPoint.SCALE,
                            TimeInForce.FOK,
                            OrderStatus.NEW,
                            300L);

            MatchResult result = engine.processOrder(takerBuy);

            assertThat(result.trades()).isEmpty();
            assertThat(result.cancelledMakers()).isEmpty();
            assertThat(result.restedOnBook()).isFalse();
            assertThat(takerBuy.getStatus()).isEqualTo(OrderStatus.REJECTED);
            assertThat(takerBuy.getFilledQuantity()).isEqualTo(0L);

            // BOTH makers remain on the book completely untouched!
            assertThat(orderBook.totalOrdersCount()).isEqualTo(2);
            assertThat(orderBook.getOrder(1L).getStatus()).isEqualTo(OrderStatus.NEW);
            assertThat(orderBook.getOrder(2L).getStatus()).isEqualTo(OrderStatus.NEW);
        }

        @Test
        @DisplayName(
                "FOK with same-user makers: if non-self liquidity is sufficient, cancels self-maker via STP and fills against others")
        void takerFokWithSelfMakersSufficientLiquidity() {
            UUID userA = UUID.randomUUID();
            UUID userB = UUID.randomUUID();
            long price = 60_000 * FixedPoint.SCALE;

            createRestingAsk(1L, userA, price, 2 * FixedPoint.SCALE, 100L);
            createRestingAsk(2L, userB, price, 5 * FixedPoint.SCALE, 200L);

            // User A requests 4 BTC. Non-self is 5 BTC -> Sufficient!
            Order takerBuy =
                    createOrder(
                            3L,
                            userA,
                            OrderSide.BUY,
                            price,
                            4 * FixedPoint.SCALE,
                            TimeInForce.FOK,
                            OrderStatus.NEW,
                            300L);

            MatchResult result = engine.processOrder(takerBuy);

            assertThat(result.cancelledMakers()).hasSize(1);
            assertThat(result.cancelledMakers().get(0).getOrderId()).isEqualTo(1L);
            assertThat(result.trades()).hasSize(1);
            assertThat(result.trades().get(0).quantity()).isEqualByComparingTo("4.00000000");
            assertThat(result.restedOnBook()).isFalse();
            assertThat(takerBuy.getStatus()).isEqualTo(OrderStatus.FILLED);
            assertThat(takerBuy.getFilledQuantity()).isEqualTo(4 * FixedPoint.SCALE);
            assertThat(takerBuy.getRemainingQuantity()).isEqualTo(0L);

            Order remainingAsk = orderBook.getOrder(2L);
            assertThat(remainingAsk.getRemainingQuantity()).isEqualTo(FixedPoint.SCALE);
        }

        @Test
        @DisplayName("SELL FOK matches bids when sufficient and rejects when insufficient")
        void sellTakerFokExecutionAndRejection() {
            UUID maker = UUID.randomUUID();
            UUID taker = UUID.randomUUID();
            long price = 60_000 * FixedPoint.SCALE;

            createRestingBid(1L, maker, price, 3 * FixedPoint.SCALE, 100L);

            // Insufficient SELL FOK: asks for 4 BTC, only 3 available
            Order takerSellInsufficient =
                    createOrder(
                            2L,
                            taker,
                            OrderSide.SELL,
                            price,
                            4 * FixedPoint.SCALE,
                            TimeInForce.FOK,
                            OrderStatus.NEW,
                            200L);

            MatchResult rejResult = engine.processOrder(takerSellInsufficient);
            assertThat(rejResult.trades()).isEmpty();
            assertThat(takerSellInsufficient.getStatus()).isEqualTo(OrderStatus.REJECTED);
            assertThat(orderBook.getOrder(1L).getStatus()).isEqualTo(OrderStatus.NEW);

            // Sufficient SELL FOK: asks for 3 BTC, exactly 3 available
            Order takerSellSufficient =
                    createOrder(
                            3L,
                            taker,
                            OrderSide.SELL,
                            price,
                            3 * FixedPoint.SCALE,
                            TimeInForce.FOK,
                            OrderStatus.NEW,
                            300L);

            MatchResult fillResult = engine.processOrder(takerSellSufficient);
            assertThat(fillResult.trades()).hasSize(1);
            assertThat(takerSellSufficient.getStatus()).isEqualTo(OrderStatus.FILLED);
            assertThat(orderBook.totalOrdersCount()).isEqualTo(0);
        }

        @Test
        @DisplayName("GTC order with PENDING_NEW transitions to NEW when resting on book")
        void gtcPendingNewTransitionsToNewWhenResting() {
            UUID taker = UUID.randomUUID();
            Order takerBuy =
                    createOrder(
                            1L,
                            taker,
                            OrderSide.BUY,
                            50_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE,
                            TimeInForce.GTC,
                            OrderStatus.PENDING_NEW,
                            100L);

            MatchResult result = engine.processOrder(takerBuy);
            assertThat(result.trades()).isEmpty();
            assertThat(result.restedOnBook()).isTrue();
            assertThat(takerBuy.getStatus()).isEqualTo(OrderStatus.NEW);
            assertThat(orderBook.getOrder(1L)).isNotNull();
        }

        @Test
        @DisplayName("FOK order throws IllegalStateException if remainder exists after matching")
        void fokThrowsIllegalStateExceptionIfRemainderExists() {
            OrderBook mockBook = mock(OrderBook.class);
            when(mockBook.getSymbol()).thenReturn(SYMBOL);
            when(mockBook.hasSufficientLiquidity(any(Order.class))).thenReturn(true);
            when(mockBook.peekBestMaker(any(OrderSide.class))).thenReturn(null);
            MatchingEngine customEngine = new MatchingEngine(SYMBOL, mockBook, 100L);

            Order fokOrder =
                    createOrder(
                            1L,
                            UUID.randomUUID(),
                            OrderSide.BUY,
                            50_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE,
                            TimeInForce.FOK,
                            OrderStatus.NEW,
                            100L);

            assertThatThrownBy(() -> customEngine.processOrder(fokOrder))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining(
                            "FOK order cannot have unfulfilled remainder after matching");
        }
    }

    @Nested
    @DisplayName("market orders and slippage collar")
    class MarketOrderTests {

        @Test
        @DisplayName("market buy walks multiple price levels and generates trades")
        void marketBuyWalksMultipleLevelsAndGeneratesTrades() {
            UUID maker1 = UUID.randomUUID();
            UUID maker2 = UUID.randomUUID();
            UUID maker3 = UUID.randomUUID();
            UUID taker = UUID.randomUUID();

            long ask1 = 60_000 * FixedPoint.SCALE;
            long ask2 = 61_000 * FixedPoint.SCALE;
            long ask3 = 62_000 * FixedPoint.SCALE;
            long qty1 = FixedPoint.SCALE;
            long qty2 = FixedPoint.SCALE;
            long qty3 = FixedPoint.SCALE;

            Order makerOrder1 = createRestingAsk(1L, maker1, ask1, qty1, 100L);
            Order makerOrder2 = createRestingAsk(2L, maker2, ask2, qty2, 101L);
            Order makerOrder3 = createRestingAsk(3L, maker3, ask3, qty3, 102L);

            // Taker market order buys 3 BTC (1 BTC from each of the 3 price levels)
            long totalBuyQty = 3 * FixedPoint.SCALE;
            Order takerMarketBuy =
                    Order.market(
                            10L,
                            UUID.randomUUID(),
                            taker,
                            SYMBOL,
                            OrderSide.BUY,
                            totalBuyQty,
                            200L);

            MatchResult result = engine.processOrder(takerMarketBuy);

            assertThat(result.trades()).hasSize(3);
            assertThat(result.restedOnBook()).isFalse();
            assertThat(result.cancelledMakers()).isEmpty();

            // Trade 1 (at ask1 = 60,000, 1 BTC)
            TradeExecutedEvent trade1 = result.trades().get(0);
            assertThat(trade1.price()).isEqualTo(FixedPoint.toBigDecimal(ask1));
            assertThat(trade1.quantity()).isEqualTo(FixedPoint.toBigDecimal(qty1));
            assertThat(trade1.maker().orderId()).isEqualTo(makerOrder1.getExternalOrderId());
            assertThat(trade1.taker().orderPrice()).isNull();
            assertThat(trade1.taker().releasedQuoteAmount()).isNull();

            // Trade 2 (at ask2 = 61,000, 1 BTC)
            TradeExecutedEvent trade2 = result.trades().get(1);
            assertThat(trade2.price()).isEqualTo(FixedPoint.toBigDecimal(ask2));
            assertThat(trade2.quantity()).isEqualTo(FixedPoint.toBigDecimal(qty2));
            assertThat(trade2.maker().orderId()).isEqualTo(makerOrder2.getExternalOrderId());
            assertThat(trade2.taker().orderPrice()).isNull();
            assertThat(trade2.taker().releasedQuoteAmount()).isNull();

            // Trade 3 (at ask3 = 62,000, 1 BTC)
            TradeExecutedEvent trade3 = result.trades().get(2);
            assertThat(trade3.price()).isEqualTo(FixedPoint.toBigDecimal(ask3));
            assertThat(trade3.quantity()).isEqualTo(FixedPoint.toBigDecimal(qty3));
            assertThat(trade3.maker().orderId()).isEqualTo(makerOrder3.getExternalOrderId());
            assertThat(trade3.taker().orderPrice()).isNull();
            assertThat(trade3.taker().releasedQuoteAmount()).isNull();

            // Taker status
            assertThat(takerMarketBuy.getStatus()).isEqualTo(OrderStatus.FILLED);
            assertThat(takerMarketBuy.getFilledQuantity()).isEqualTo(totalBuyQty);
            assertThat(takerMarketBuy.getRemainingQuantity()).isEqualTo(0L);

            // Maker status
            assertThat(makerOrder1.getStatus()).isEqualTo(OrderStatus.FILLED);
            assertThat(makerOrder2.getStatus()).isEqualTo(OrderStatus.FILLED);
            assertThat(makerOrder3.getStatus()).isEqualTo(OrderStatus.FILLED);

            // Orderbook state: all consumed, book is empty
            assertThat(orderBook.totalOrdersCount()).isEqualTo(0);
            assertThat(orderBook.getBestAsk()).isEqualTo(0L);
            assertThat(orderBook.getTotalAskVolume()).isEqualTo(0L);
        }

        @Test
        @DisplayName("market order exceeding collar with zero fills is rejected")
        void marketOrderExceedingCollarWithZeroFillIsRejected() {
            UUID userA = UUID.randomUUID();
            UUID userB = UUID.randomUUID();

            // Ask 1 belongs to userA at 60,000 (BBO)
            Order ask1 =
                    createRestingAsk(1L, userA, 60_000 * FixedPoint.SCALE, FixedPoint.SCALE, 100L);
            // Ask 2 belongs to userB at 64,000 (> 60,000 * 1.05 = 63,000 collar)
            Order ask2 =
                    createRestingAsk(2L, userB, 64_000 * FixedPoint.SCALE, FixedPoint.SCALE, 101L);

            // User A submits market buy for 1 BTC
            // Ask 1 will be cancelled by Self-Trade Prevention (CANCEL_MAKER)
            // Ask 2 exceeds collar (64k > 63k) and is blocked
            Order takerMarketBuy =
                    Order.market(
                            10L,
                            UUID.randomUUID(),
                            userA,
                            SYMBOL,
                            OrderSide.BUY,
                            FixedPoint.SCALE,
                            200L);

            MatchResult result = engine.processOrder(takerMarketBuy);

            assertThat(result.trades()).isEmpty();
            assertThat(result.cancelledMakers()).containsExactly(ask1);
            assertThat(result.restedOnBook()).isFalse();

            // Zero fill when collar exceeded -> REJECTED
            assertThat(takerMarketBuy.getStatus()).isEqualTo(OrderStatus.REJECTED);
            assertThat(takerMarketBuy.getFilledQuantity()).isEqualTo(0L);
            assertThat(takerMarketBuy.getRemainingQuantity()).isEqualTo(FixedPoint.SCALE);

            // Ask 2 remains on book untouched
            assertThat(orderBook.totalOrdersCount()).isEqualTo(1);
            assertThat(orderBook.getOrder(ask2.getOrderId())).isNotNull();
        }

        @Test
        @DisplayName("market order partially filled within collar has unfilled remainder expired")
        void marketOrderPartiallyFilledWithinCollarRemainderExpired() {
            UUID maker1 = UUID.randomUUID();
            UUID maker2 = UUID.randomUUID();
            UUID maker3 = UUID.randomUUID();
            UUID taker = UUID.randomUUID();

            long ask1 = 60_000 * FixedPoint.SCALE;
            long ask2 = 61_000 * FixedPoint.SCALE;
            long ask3 = 65_000 * FixedPoint.SCALE; // Exceeds 60,000 + 5% = 63,000 collar

            Order makerOrder1 = createRestingAsk(1L, maker1, ask1, FixedPoint.SCALE, 100L);
            Order makerOrder2 = createRestingAsk(2L, maker2, ask2, FixedPoint.SCALE, 101L);
            Order makerOrder3 = createRestingAsk(3L, maker3, ask3, FixedPoint.SCALE, 102L);

            // Taker requests 3 BTC
            Order takerMarketBuy =
                    Order.market(
                            10L,
                            UUID.randomUUID(),
                            taker,
                            SYMBOL,
                            OrderSide.BUY,
                            3 * FixedPoint.SCALE,
                            200L);

            MatchResult result = engine.processOrder(takerMarketBuy);

            // Trades for levels 1 and 2
            assertThat(result.trades()).hasSize(2);
            assertThat(result.restedOnBook()).isFalse();

            // Remaining 1 BTC exceeds collar -> EXPIRED
            assertThat(takerMarketBuy.getStatus()).isEqualTo(OrderStatus.EXPIRED);
            assertThat(takerMarketBuy.getFilledQuantity()).isEqualTo(2 * FixedPoint.SCALE);
            assertThat(takerMarketBuy.getRemainingQuantity()).isEqualTo(FixedPoint.SCALE);

            // Invariant check
            assertThat(takerMarketBuy.getInitialQuantity())
                    .isEqualTo(
                            takerMarketBuy.getFilledQuantity()
                                    + takerMarketBuy.getRemainingQuantity());

            // Maker status
            assertThat(makerOrder1.getStatus()).isEqualTo(OrderStatus.FILLED);
            assertThat(makerOrder2.getStatus()).isEqualTo(OrderStatus.FILLED);
            assertThat(makerOrder3.getStatus()).isEqualTo(OrderStatus.NEW);

            // Maker 3 remains resting on book
            assertThat(orderBook.totalOrdersCount()).isEqualTo(1);
            assertThat(orderBook.getBestAsk()).isEqualTo(ask3);
            assertThat(makerOrder3.getStatus()).isEqualTo(OrderStatus.NEW);
        }

        @Test
        @DisplayName("market order on empty book is rejected immediately")
        void marketOrderOnEmptyBookIsRejected() {
            UUID taker = UUID.randomUUID();
            Order takerMarketBuy =
                    Order.market(
                            10L,
                            UUID.randomUUID(),
                            taker,
                            SYMBOL,
                            OrderSide.BUY,
                            FixedPoint.SCALE,
                            200L);

            MatchResult result = engine.processOrder(takerMarketBuy);

            assertThat(result.trades()).isEmpty();
            assertThat(result.cancelledMakers()).isEmpty();
            assertThat(result.restedOnBook()).isFalse();
            assertThat(takerMarketBuy.getStatus()).isEqualTo(OrderStatus.REJECTED);
            assertThat(takerMarketBuy.getFilledQuantity()).isEqualTo(0L);
            assertThat(takerMarketBuy.getRemainingQuantity()).isEqualTo(FixedPoint.SCALE);
        }

        @Test
        @DisplayName("market sell walks bid book within collar and respects safety floor")
        void marketSellWalksBidBookWithinCollar() {
            UUID maker1 = UUID.randomUUID();
            UUID maker2 = UUID.randomUUID();
            UUID maker3 = UUID.randomUUID();
            UUID taker = UUID.randomUUID();

            long bid1 = 60_000 * FixedPoint.SCALE;
            long bid2 = 59_000 * FixedPoint.SCALE;
            long bid3 = 58_000 * FixedPoint.SCALE;
            // BBO = 60,000. Collar floor = 60,000 - 5% = 57,000. All 3 bids >= 57,000.

            Order makerBid1 = createRestingBid(1L, maker1, bid1, FixedPoint.SCALE, 100L);
            Order makerBid2 = createRestingBid(2L, maker2, bid2, FixedPoint.SCALE, 101L);
            Order makerBid3 = createRestingBid(3L, maker3, bid3, FixedPoint.SCALE, 102L);

            Order takerMarketSell =
                    Order.market(
                            10L,
                            UUID.randomUUID(),
                            taker,
                            SYMBOL,
                            OrderSide.SELL,
                            3 * FixedPoint.SCALE,
                            200L);

            MatchResult result = engine.processOrder(takerMarketSell);

            assertThat(result.trades()).hasSize(3);
            assertThat(result.trades().get(0).price()).isEqualTo(FixedPoint.toBigDecimal(bid1));
            assertThat(result.trades().get(1).price()).isEqualTo(FixedPoint.toBigDecimal(bid2));
            assertThat(result.trades().get(2).price()).isEqualTo(FixedPoint.toBigDecimal(bid3));

            assertThat(takerMarketSell.getStatus()).isEqualTo(OrderStatus.FILLED);
            assertThat(takerMarketSell.getFilledQuantity()).isEqualTo(3 * FixedPoint.SCALE);
            assertThat(takerMarketSell.getRemainingQuantity()).isEqualTo(0L);
            assertThat(result.restedOnBook()).isFalse();

            // Verify maker statuses
            assertThat(makerBid1.getStatus()).isEqualTo(OrderStatus.FILLED);
            assertThat(makerBid2.getStatus()).isEqualTo(OrderStatus.FILLED);
            assertThat(makerBid3.getStatus()).isEqualTo(OrderStatus.FILLED);
            assertThat(orderBook.totalOrdersCount()).isEqualTo(0);

            // Verify seller fee asset is quote
            assertThat(result.trades().get(0).taker().feeAsset()).isEqualTo(SYMBOL.quote());
            // Seller taker has releasedQuoteAmount = null (price improvement is buyer only)
            assertThat(result.trades().get(0).taker().releasedQuoteAmount()).isNull();
            assertThat(result.trades().get(0).taker().orderPrice()).isNull();
        }

        @Test
        @DisplayName("market sell collar calculation safety floor enforces minimum 1 satoshi")
        void marketSellCollarSafetyFloorEnforcesMinimumOneSatoshi() {
            // Test penny asset where bid is 10 satoshis and slippage is 50% (5000 bps)
            // delta = (10 * 5000) / 10000 = 5 satoshis. Floor = 5 satoshis >= 1L.
            MatchingEngine highSlippageEngine = new MatchingEngine(SYMBOL, orderBook, 0L, 5000L);

            long tinyBid = 10L; // 10 satoshis
            createRestingBid(1L, UUID.randomUUID(), tinyBid, FixedPoint.SCALE, 100L);

            Order takerMarketSell =
                    Order.market(
                            10L,
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            SYMBOL,
                            OrderSide.SELL,
                            FixedPoint.SCALE,
                            200L);

            MatchResult result = highSlippageEngine.processOrder(takerMarketSell);
            assertThat(result.trades()).hasSize(1);
            assertThat(result.trades().get(0).price()).isEqualTo(FixedPoint.toBigDecimal(tinyBid));
        }

        @Test
        @DisplayName(
                "market order walking book triggers Self-Trade Prevention without stopping match")
        void marketOrderWalkWithSelfTradePrevention() {
            UUID userA = UUID.randomUUID();
            UUID userB = UUID.randomUUID();

            Order ask1 =
                    createRestingAsk(1L, userA, 60_000 * FixedPoint.SCALE, FixedPoint.SCALE, 100L);
            Order ask2 =
                    createRestingAsk(2L, userB, 60_500 * FixedPoint.SCALE, FixedPoint.SCALE, 101L);

            Order takerMarketBuy =
                    Order.market(
                            10L,
                            UUID.randomUUID(),
                            userA,
                            SYMBOL,
                            OrderSide.BUY,
                            FixedPoint.SCALE,
                            200L);

            MatchResult result = engine.processOrder(takerMarketBuy);

            // Maker 1 cancelled by STP, Maker 2 matched
            assertThat(result.cancelledMakers()).containsExactly(ask1);
            assertThat(ask1.getStatus()).isEqualTo(OrderStatus.CANCELLED);
            assertThat(ask2.getStatus()).isEqualTo(OrderStatus.FILLED);
            assertThat(orderBook.totalOrdersCount()).isEqualTo(0);
            assertThat(result.trades()).hasSize(1);
            assertThat(result.trades().get(0).price())
                    .isEqualTo(FixedPoint.toBigDecimal(60_500 * FixedPoint.SCALE));
            assertThat(takerMarketBuy.getStatus()).isEqualTo(OrderStatus.FILLED);
        }

        @Test
        @DisplayName("validates order invariants and rejects invalid market configurations")
        void marketOrderValidations() {
            // Market order must have IOC
            Order gtcMarketOrder =
                    new Order(
                            10L,
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            SYMBOL,
                            OrderSide.BUY,
                            OrderType.MARKET,
                            TimeInForce.GTC,
                            0L,
                            FixedPoint.SCALE,
                            OrderStatus.NEW,
                            100L);

            assertThatThrownBy(() -> engine.processOrder(gtcMarketOrder))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("MARKET orders must have IOC time-in-force");

            // Order constructor rejects non-zero price for MARKET
            assertThatThrownBy(
                            () ->
                                    new Order(
                                            11L,
                                            UUID.randomUUID(),
                                            UUID.randomUUID(),
                                            SYMBOL,
                                            OrderSide.BUY,
                                            OrderType.MARKET,
                                            TimeInForce.IOC,
                                            100L,
                                            FixedPoint.SCALE,
                                            OrderStatus.NEW,
                                            100L))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("MARKET orders must have price = 0");

            // Order constructor rejects non-positive price for LIMIT
            assertThatThrownBy(
                            () ->
                                    new Order(
                                            12L,
                                            UUID.randomUUID(),
                                            UUID.randomUUID(),
                                            SYMBOL,
                                            OrderSide.BUY,
                                            OrderType.LIMIT,
                                            TimeInForce.GTC,
                                            0L,
                                            FixedPoint.SCALE,
                                            OrderStatus.NEW,
                                            100L))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("price must be positive");
        }
    }

    @Nested
    @DisplayName("stop-limit orders and LTP trigger pipeline")
    class StopLimitOrderTests {

        private Order createStopOrder(
                long orderId,
                UUID userId,
                OrderSide side,
                long limitPrice,
                long stopPrice,
                long quantity) {
            return Order.stopLimit(
                    orderId,
                    UUID.randomUUID(),
                    userId,
                    SYMBOL,
                    side,
                    limitPrice,
                    stopPrice,
                    quantity,
                    100L + orderId);
        }

        private Order createLimitOrder(
                long orderId, UUID userId, OrderSide side, long price, long quantity) {
            return createOrder(
                    orderId,
                    userId,
                    side,
                    price,
                    quantity,
                    TimeInForce.GTC,
                    OrderStatus.NEW,
                    100L + orderId);
        }

        @Test
        @DisplayName(
                "placing stop-limit order when LTP is 0 stores in StopOrderBook as UNTRIGGERED")
        void placeStopLimitWhenLtpZero() {
            UUID userId = UUID.randomUUID();
            long stopPrice = 60_000 * FixedPoint.SCALE;
            long limitPrice = 61_000 * FixedPoint.SCALE;
            long quantity = FixedPoint.SCALE;

            Order stopBuy =
                    createStopOrder(10L, userId, OrderSide.BUY, limitPrice, stopPrice, quantity);

            MatchResult result = engine.processOrder(stopBuy);

            assertThat(result.trades()).isEmpty();
            assertThat(result.cancelledMakers()).isEmpty();
            assertThat(result.triggeredEvents()).isEmpty();
            assertThat(result.restedOnBook()).isFalse();
            assertThat(stopBuy.getStatus()).isEqualTo(OrderStatus.UNTRIGGERED);

            assertThat(engine.getStopOrderBook().totalOrdersCount()).isEqualTo(1);
            assertThat(engine.getStopOrderBook().getOrder(10L)).isSameAs(stopBuy);
            assertThat(orderBook.totalOrdersCount()).isEqualTo(0);
        }

        @Test
        @DisplayName("immediate trigger rejection on placement when LTP is already past stopPrice")
        void immediateTriggerRejections() {
            // Establish LTP at 60,000
            UUID maker = UUID.randomUUID();
            UUID taker = UUID.randomUUID();
            createRestingAsk(1L, maker, 60_000 * FixedPoint.SCALE, FixedPoint.SCALE, 100L);
            Order takerBuy =
                    createOrder(
                            2L,
                            taker,
                            OrderSide.BUY,
                            60_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE,
                            TimeInForce.GTC,
                            OrderStatus.NEW,
                            200L);
            engine.processOrder(takerBuy);
            assertThat(engine.getLastTradedPrice()).isEqualTo(60_000 * FixedPoint.SCALE);

            // Stop-buy with stopPrice <= 60,000 rejected
            Order stopBuyImmediate =
                    createStopOrder(
                            3L,
                            UUID.randomUUID(),
                            OrderSide.BUY,
                            61_000 * FixedPoint.SCALE,
                            59_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE);
            assertThatThrownBy(() -> engine.processOrder(stopBuyImmediate))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Stop-buy price")
                    .hasMessageContaining("would trigger immediately");

            // Stop-buy with stopPrice == 60,000 rejected
            Order stopBuyAtLtp =
                    createStopOrder(
                            4L,
                            UUID.randomUUID(),
                            OrderSide.BUY,
                            61_000 * FixedPoint.SCALE,
                            60_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE);
            assertThatThrownBy(() -> engine.processOrder(stopBuyAtLtp))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("would trigger immediately");

            // Stop-sell with stopPrice >= 60,000 rejected
            Order stopSellImmediate =
                    createStopOrder(
                            5L,
                            UUID.randomUUID(),
                            OrderSide.SELL,
                            58_000 * FixedPoint.SCALE,
                            61_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE);
            assertThatThrownBy(() -> engine.processOrder(stopSellImmediate))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Stop-sell price")
                    .hasMessageContaining("would trigger immediately");

            // Stop-sell with stopPrice == 60,000 rejected
            Order stopSellAtLtp =
                    createStopOrder(
                            6L,
                            UUID.randomUUID(),
                            OrderSide.SELL,
                            58_000 * FixedPoint.SCALE,
                            60_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE);
            assertThatThrownBy(() -> engine.processOrder(stopSellAtLtp))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("would trigger immediately");

            // Non-immediate stop orders are accepted
            Order validStopBuy =
                    createStopOrder(
                            7L,
                            UUID.randomUUID(),
                            OrderSide.BUY,
                            63_000 * FixedPoint.SCALE,
                            62_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE);
            MatchResult resBuy = engine.processOrder(validStopBuy);
            assertThat(resBuy.takerOrder().getStatus()).isEqualTo(OrderStatus.UNTRIGGERED);

            Order validStopSell =
                    createStopOrder(
                            8L,
                            UUID.randomUUID(),
                            OrderSide.SELL,
                            57_000 * FixedPoint.SCALE,
                            58_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE);
            MatchResult resSell = engine.processOrder(validStopSell);
            assertThat(resSell.takerOrder().getStatus()).isEqualTo(OrderStatus.UNTRIGGERED);
        }

        @Test
        @DisplayName(
                "trade moves LTP past stop-buy: triggers, converts to limit, emits event, and matches")
        void stopBuyTriggersAndMatches() {
            UUID maker1 = UUID.randomUUID();
            UUID maker2 = UUID.randomUUID();
            UUID taker1 = UUID.randomUUID();
            UUID stopUser = UUID.randomUUID();

            // Sells on book: 1 BTC at 60k, 1 BTC at 62k
            createRestingAsk(1L, maker1, 60_000 * FixedPoint.SCALE, FixedPoint.SCALE, 100L);
            createRestingAsk(2L, maker2, 62_000 * FixedPoint.SCALE, FixedPoint.SCALE, 101L);

            // Place Stop-Buy: triggers at 60k, limit price 62k, quantity 1 BTC
            Order stopBuy =
                    createStopOrder(
                            3L,
                            stopUser,
                            OrderSide.BUY,
                            62_000 * FixedPoint.SCALE,
                            60_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE);
            engine.processOrder(stopBuy);
            assertThat(stopBuy.getStatus()).isEqualTo(OrderStatus.UNTRIGGERED);

            // Taker buy at 60k matches maker1 -> sets LTP to 60k
            Order takerBuy =
                    createOrder(
                            4L,
                            taker1,
                            OrderSide.BUY,
                            60_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE,
                            TimeInForce.GTC,
                            OrderStatus.NEW,
                            200L);
            MatchResult result = engine.processOrder(takerBuy);

            // Result should contain:
            // 1. Initial trade between takerBuy and maker1 at 60k
            // 2. Trigger event for stopBuy
            // 3. Trade between triggered stopBuy and maker2 at 62k
            assertThat(result.trades()).hasSize(2);
            assertThat(result.triggeredEvents()).hasSize(1);

            TradeExecutedEvent trade1 = result.trades().get(0);
            assertThat(trade1.price())
                    .isEqualTo(FixedPoint.toBigDecimal(60_000 * FixedPoint.SCALE));
            assertThat(trade1.taker().orderId()).isEqualTo(takerBuy.getExternalOrderId());

            OrderTriggeredEvent triggeredEvent = result.triggeredEvents().get(0);
            assertThat(triggeredEvent.orderId()).isEqualTo(stopBuy.getExternalOrderId());
            assertThat(triggeredEvent.userId()).isEqualTo(stopUser);
            assertThat(triggeredEvent.stopPrice())
                    .isEqualTo(FixedPoint.toBigDecimal(60_000 * FixedPoint.SCALE));
            assertThat(triggeredEvent.price())
                    .isEqualTo(FixedPoint.toBigDecimal(62_000 * FixedPoint.SCALE));
            assertThat(triggeredEvent.status()).isEqualTo(OrderStatus.TRIGGERED);

            TradeExecutedEvent trade2 = result.trades().get(1);
            assertThat(trade2.price())
                    .isEqualTo(FixedPoint.toBigDecimal(62_000 * FixedPoint.SCALE));
            assertThat(trade2.taker().orderId()).isEqualTo(stopBuy.getExternalOrderId());
            assertThat(trade2.timestamp()).isEqualTo(trade1.timestamp());

            // Order statuses
            assertThat(stopBuy.getStatus()).isEqualTo(OrderStatus.FILLED);
            assertThat(stopBuy.getType()).isEqualTo(OrderType.LIMIT);
            assertThat(engine.getLastTradedPrice()).isEqualTo(62_000 * FixedPoint.SCALE);
            assertThat(engine.getStopOrderBook().totalOrdersCount()).isEqualTo(0);
            assertThat(orderBook.totalOrdersCount()).isEqualTo(0);
        }

        @Test
        @DisplayName(
                "trade moves LTP past stop-sell: triggers, converts to limit, emits event, and matches")
        void stopSellTriggersAndMatches() {
            UUID maker1 = UUID.randomUUID();
            UUID maker2 = UUID.randomUUID();
            UUID taker1 = UUID.randomUUID();
            UUID stopUser = UUID.randomUUID();

            // Bids on book: 1 BTC at 60k, 1 BTC at 58k
            createRestingBid(1L, maker1, 60_000 * FixedPoint.SCALE, FixedPoint.SCALE, 100L);
            createRestingBid(2L, maker2, 58_000 * FixedPoint.SCALE, FixedPoint.SCALE, 101L);

            // Place Stop-Sell: triggers when LTP <= 60k, limit price 58k, quantity 1 BTC
            Order stopSell =
                    createStopOrder(
                            3L,
                            stopUser,
                            OrderSide.SELL,
                            58_000 * FixedPoint.SCALE,
                            60_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE);
            engine.processOrder(stopSell);
            assertThat(stopSell.getStatus()).isEqualTo(OrderStatus.UNTRIGGERED);

            // Taker sell at 60k matches maker1 -> sets LTP to 60k -> triggers stopSell
            Order takerSell =
                    createOrder(
                            4L,
                            taker1,
                            OrderSide.SELL,
                            60_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE,
                            TimeInForce.GTC,
                            OrderStatus.NEW,
                            200L);
            MatchResult result = engine.processOrder(takerSell);

            assertThat(result.trades()).hasSize(2);
            assertThat(result.triggeredEvents()).hasSize(1);

            TradeExecutedEvent trade1 = result.trades().get(0);
            assertThat(trade1.price())
                    .isEqualTo(FixedPoint.toBigDecimal(60_000 * FixedPoint.SCALE));

            OrderTriggeredEvent triggeredEvent = result.triggeredEvents().get(0);
            assertThat(triggeredEvent.orderId()).isEqualTo(stopSell.getExternalOrderId());
            assertThat(triggeredEvent.stopPrice())
                    .isEqualTo(FixedPoint.toBigDecimal(60_000 * FixedPoint.SCALE));

            TradeExecutedEvent trade2 = result.trades().get(1);
            assertThat(trade2.price())
                    .isEqualTo(FixedPoint.toBigDecimal(58_000 * FixedPoint.SCALE));
            assertThat(trade2.taker().orderId()).isEqualTo(stopSell.getExternalOrderId());
            assertThat(trade2.timestamp()).isEqualTo(result.trades().get(0).timestamp());

            assertThat(stopSell.getStatus()).isEqualTo(OrderStatus.FILLED);
            assertThat(engine.getLastTradedPrice()).isEqualTo(58_000 * FixedPoint.SCALE);
            assertThat(engine.getStopOrderBook().totalOrdersCount()).isEqualTo(0);
        }

        @Test
        @DisplayName(
                "cascading triggers: trade A triggers stop B, stop B trades and triggers stop C")
        void cascadingTriggersChain() {
            UUID maker1 = UUID.randomUUID();
            UUID maker2 = UUID.randomUUID();
            UUID maker3 = UUID.randomUUID();

            // Resting bids at 60k, 58k, 56k
            createRestingBid(1L, maker1, 60_000 * FixedPoint.SCALE, FixedPoint.SCALE, 100L);
            createRestingBid(2L, maker2, 58_000 * FixedPoint.SCALE, FixedPoint.SCALE, 101L);
            createRestingBid(3L, maker3, 56_000 * FixedPoint.SCALE, FixedPoint.SCALE, 102L);

            // Stop-Sell 1: triggers at 60k, sells down to 58k
            Order stopSell1 =
                    createStopOrder(
                            4L,
                            UUID.randomUUID(),
                            OrderSide.SELL,
                            58_000 * FixedPoint.SCALE,
                            60_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE);
            engine.processOrder(stopSell1);

            // Stop-Sell 2: triggers at 58k, sells down to 56k
            Order stopSell2 =
                    createStopOrder(
                            5L,
                            UUID.randomUUID(),
                            OrderSide.SELL,
                            56_000 * FixedPoint.SCALE,
                            58_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE);
            engine.processOrder(stopSell2);

            assertThat(engine.getStopOrderBook().totalOrdersCount()).isEqualTo(2);

            // Initial taker sell at 60k kicks off the cascade!
            Order initialTaker =
                    createOrder(
                            6L,
                            UUID.randomUUID(),
                            OrderSide.SELL,
                            60_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE,
                            TimeInForce.GTC,
                            OrderStatus.NEW,
                            200L);

            MatchResult result = engine.processOrder(initialTaker);

            // Expected 3 trades (60k, 58k, 56k) and 2 triggered events
            assertThat(result.trades()).hasSize(3);
            assertThat(result.triggeredEvents()).hasSize(2);

            assertThat(result.trades().get(0).price())
                    .isEqualTo(FixedPoint.toBigDecimal(60_000 * FixedPoint.SCALE));
            assertThat(result.trades().get(1).price())
                    .isEqualTo(FixedPoint.toBigDecimal(58_000 * FixedPoint.SCALE));
            assertThat(result.trades().get(2).price())
                    .isEqualTo(FixedPoint.toBigDecimal(56_000 * FixedPoint.SCALE));

            assertThat(result.triggeredEvents().get(0).orderId())
                    .isEqualTo(stopSell1.getExternalOrderId());
            assertThat(result.triggeredEvents().get(1).orderId())
                    .isEqualTo(stopSell2.getExternalOrderId());

            assertThat(stopSell1.getStatus()).isEqualTo(OrderStatus.FILLED);
            assertThat(stopSell2.getStatus()).isEqualTo(OrderStatus.FILLED);
            assertThat(engine.getLastTradedPrice()).isEqualTo(56_000 * FixedPoint.SCALE);
            assertThat(engine.getStopOrderBook().totalOrdersCount()).isEqualTo(0);
        }

        @Test
        @DisplayName("triggered stop order limit price not crossing rests on order book as maker")
        void triggeredStopOrderRestsOnBookWhenNotCrossing() {
            // Asks on book at 60k and 65k
            createRestingAsk(
                    1L, UUID.randomUUID(), 60_000 * FixedPoint.SCALE, FixedPoint.SCALE, 100L);
            createRestingAsk(
                    2L, UUID.randomUUID(), 65_000 * FixedPoint.SCALE, FixedPoint.SCALE, 101L);

            // Stop-Buy: triggers at 60k, but limit price is 61k (doesn't reach 65k ask)
            Order stopBuy =
                    createStopOrder(
                            3L,
                            UUID.randomUUID(),
                            OrderSide.BUY,
                            61_000 * FixedPoint.SCALE,
                            60_000 * FixedPoint.SCALE,
                            2 * FixedPoint.SCALE);
            engine.processOrder(stopBuy);

            // Taker buy at 60k trades with maker1 -> sets LTP to 60k -> triggers stopBuy
            Order takerBuy =
                    createOrder(
                            4L,
                            UUID.randomUUID(),
                            OrderSide.BUY,
                            60_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE,
                            TimeInForce.GTC,
                            OrderStatus.NEW,
                            200L);

            MatchResult result = engine.processOrder(takerBuy);

            // 1 trade (initial taker with ask 60k). stopBuy triggers, but its limit price 61k
            // cannot
            // cross next ask at 65k. So stopBuy rests on active book at 61k!
            assertThat(result.trades()).hasSize(1);
            assertThat(result.triggeredEvents()).hasSize(1);

            assertThat(stopBuy.getStatus()).isEqualTo(OrderStatus.NEW);
            assertThat(stopBuy.getType()).isEqualTo(OrderType.LIMIT);
            assertThat(engine.getStopOrderBook().totalOrdersCount()).isEqualTo(0);

            // Resting on active book
            assertThat(orderBook.getOrder(3L)).isSameAs(stopBuy);
            assertThat(orderBook.getBestBid()).isEqualTo(61_000 * FixedPoint.SCALE);
            assertThat(orderBook.getTotalBidVolume()).isEqualTo(2 * FixedPoint.SCALE);
        }

        @Test
        @DisplayName("cancelOrder cancels UNTRIGGERED stop order and resting limit order")
        void cancelOrderUnified() {
            // Place resting limit order
            Order limitOrder =
                    createRestingAsk(
                            1L,
                            UUID.randomUUID(),
                            60_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE,
                            100L);

            // Place stop-buy order
            Order stopBuy =
                    createStopOrder(
                            2L,
                            UUID.randomUUID(),
                            OrderSide.BUY,
                            63_000 * FixedPoint.SCALE,
                            62_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE);
            engine.processOrder(stopBuy);

            // Cancel non-existent
            assertThat(engine.cancelOrder(999L)).isNull();

            // Cancel stop order
            Order cancelledStop = engine.cancelOrder(2L);
            assertThat(cancelledStop).isSameAs(stopBuy);
            assertThat(cancelledStop.getStatus()).isEqualTo(OrderStatus.CANCELLED);
            assertThat(engine.getStopOrderBook().totalOrdersCount()).isEqualTo(0);

            // Cancel limit order
            Order cancelledLimit = engine.cancelOrder(1L);
            assertThat(cancelledLimit).isSameAs(limitOrder);
            assertThat(cancelledLimit.getStatus()).isEqualTo(OrderStatus.CANCELLED);
            assertThat(orderBook.totalOrdersCount()).isEqualTo(0);
        }

        @Test
        @DisplayName("max trigger cascade depth guard triggers exception on infinite cascade")
        void maxTriggerCascadeGuard() {
            StopOrderBook stopBook = new StopOrderBook(SYMBOL);
            // Engine with max cascade depth of 2
            MatchingEngine shallowEngine =
                    new MatchingEngine(SYMBOL, orderBook, stopBook, 0L, 0L, 500L, 2);

            // Create resting bids at 60k, 59k, 58k, 57k
            createRestingBid(
                    1L, UUID.randomUUID(), 60_000 * FixedPoint.SCALE, FixedPoint.SCALE, 100L);
            createRestingBid(
                    2L, UUID.randomUUID(), 59_000 * FixedPoint.SCALE, FixedPoint.SCALE, 101L);
            createRestingBid(
                    3L, UUID.randomUUID(), 58_000 * FixedPoint.SCALE, FixedPoint.SCALE, 102L);
            createRestingBid(
                    4L, UUID.randomUUID(), 57_000 * FixedPoint.SCALE, FixedPoint.SCALE, 103L);

            // 3 chained stop orders (depth 3 exceeds limit of 2)
            Order s1 =
                    createStopOrder(
                            5L,
                            UUID.randomUUID(),
                            OrderSide.SELL,
                            59_000 * FixedPoint.SCALE,
                            60_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE);
            Order s2 =
                    createStopOrder(
                            6L,
                            UUID.randomUUID(),
                            OrderSide.SELL,
                            58_000 * FixedPoint.SCALE,
                            59_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE);
            Order s3 =
                    createStopOrder(
                            7L,
                            UUID.randomUUID(),
                            OrderSide.SELL,
                            57_000 * FixedPoint.SCALE,
                            58_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE);

            shallowEngine.processOrder(s1);
            shallowEngine.processOrder(s2);
            shallowEngine.processOrder(s3);

            Order kickOff =
                    createOrder(
                            8L,
                            UUID.randomUUID(),
                            OrderSide.SELL,
                            60_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE,
                            TimeInForce.GTC,
                            OrderStatus.NEW,
                            200L);

            assertThatThrownBy(() -> shallowEngine.processOrder(kickOff))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Exceeded maximum trigger cascade depth: 2");
        }

        @Test
        @DisplayName("constructor with initialLastTradedPrice initializes LTP")
        void constructorWithInitialLtp() {
            MatchingEngine ltpEngine =
                    new MatchingEngine(SYMBOL, orderBook, 10L, 50_000 * FixedPoint.SCALE, 1000L);

            assertThat(ltpEngine.getLastTradedPrice()).isEqualTo(50_000 * FixedPoint.SCALE);
            assertThat(ltpEngine.getTradeSequence()).isEqualTo(10L);
            assertThat(ltpEngine.getSlippageBps()).isEqualTo(1000L);
            assertThat(ltpEngine.getMaxTriggerCascade())
                    .isEqualTo(MatchingEngine.DEFAULT_MAX_TRIGGER_CASCADE);

            assertThatThrownBy(
                            () ->
                                    new MatchingEngine(
                                            SYMBOL,
                                            orderBook,
                                            ltpEngine.getStopOrderBook(),
                                            0L,
                                            -1L,
                                            500L,
                                            100))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("initialLastTradedPrice must not be negative");

            assertThatThrownBy(
                            () ->
                                    new MatchingEngine(
                                            SYMBOL,
                                            orderBook,
                                            ltpEngine.getStopOrderBook(),
                                            0L,
                                            100L,
                                            500L,
                                            0))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("maxTriggerCascade must be positive");
        }

        @Test
        @DisplayName(
                "intermediate trade triggers stop order and assigns exact trade timestamp even if final LTP differs")
        void intermediateTradeTriggersStopOrder() {
            // Engine with initial LTP = 50,000
            MatchingEngine ltpEngine =
                    new MatchingEngine(SYMBOL, orderBook, 0L, 50_000 * FixedPoint.SCALE, 1000L);

            UUID sellerId = UUID.randomUUID();
            UUID buyerId = UUID.randomUUID();
            UUID stopUserId = UUID.randomUUID();

            // Stop-sell triggers when LTP <= 45,000 (valid because LTP=50,000 > 45,000)
            Order stopSell =
                    createStopOrder(
                            100L,
                            stopUserId,
                            OrderSide.SELL,
                            40_000 * FixedPoint.SCALE,
                            45_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE);
            ltpEngine.processOrder(stopSell);
            assertThat(stopSell.getStatus()).isEqualTo(OrderStatus.UNTRIGGERED);

            // Resting makers
            Order ask1 =
                    createLimitOrder(
                            1L,
                            sellerId,
                            OrderSide.SELL,
                            40_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE);
            Order ask2 =
                    createLimitOrder(
                            2L,
                            sellerId,
                            OrderSide.SELL,
                            60_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE);
            ltpEngine.processOrder(ask1);
            ltpEngine.processOrder(ask2);

            // Taker buy sweeps ask1 (at 40,000) then ask2 (at 60,000)
            Order takerBuy =
                    createLimitOrder(
                            3L,
                            buyerId,
                            OrderSide.BUY,
                            70_000 * FixedPoint.SCALE,
                            2 * FixedPoint.SCALE);
            MatchResult result = ltpEngine.processOrder(takerBuy);

            // Trades: trade1 @ 40,000; trade2 @ 60,000
            assertThat(result.trades()).hasSize(2);
            assertThat(result.trades().get(0).price())
                    .isEqualByComparingTo(BigDecimal.valueOf(40_000));
            assertThat(result.trades().get(1).price())
                    .isEqualByComparingTo(BigDecimal.valueOf(60_000));
            assertThat(ltpEngine.getLastTradedPrice()).isEqualTo(60_000 * FixedPoint.SCALE);

            // Stop sell was triggered by trade 1 @ 40,000!
            assertThat(result.triggeredEvents()).hasSize(1);
            OrderTriggeredEvent triggeredEvent = result.triggeredEvents().get(0);
            assertThat(triggeredEvent.side()).isEqualTo(OrderSide.SELL);
            assertThat(triggeredEvent.stopPrice()).isEqualByComparingTo(BigDecimal.valueOf(45_000));
            // Trigger timestamp matches trade 1 timestamp exactly
            assertThat(triggeredEvent.timestamp()).isEqualTo(result.trades().get(0).timestamp());
            // Stop sell converted to limit and rested on the book @ 40,000
            assertThat(stopSell.getStatus()).isEqualTo(OrderStatus.NEW);
            assertThat(stopSell.getType()).isEqualTo(OrderType.LIMIT);
            assertThat(orderBook.getOrder(100L)).isSameAs(stopSell);
        }

        @Test
        @DisplayName(
                "simultaneous bids and asks triggered by trade preserves arrival FIFO order without side bias")
        void simultaneousBidsAndAsksTriggerPreservesArrivalFifo() {
            UUID user1 = UUID.randomUUID();
            UUID user2 = UUID.randomUUID();

            // When LTP = 0, both stop-buy and stop-sell can be placed
            Order stopBuy =
                    Order.stopLimit(
                            10L,
                            UUID.randomUUID(),
                            user1,
                            SYMBOL,
                            OrderSide.BUY,
                            51_000 * FixedPoint.SCALE,
                            50_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE,
                            100L); // arrival timestamp 100

            Order stopSell =
                    Order.stopLimit(
                            20L,
                            UUID.randomUUID(),
                            user2,
                            SYMBOL,
                            OrderSide.SELL,
                            49_000 * FixedPoint.SCALE,
                            50_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE,
                            200L); // arrival timestamp 200

            engine.processOrder(stopBuy);
            engine.processOrder(stopSell);

            // Setup a trade at 50,000 that crosses both stopPrice=50,000
            Order makerAsk =
                    createLimitOrder(
                            1L,
                            UUID.randomUUID(),
                            OrderSide.SELL,
                            50_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE);
            engine.processOrder(makerAsk);

            Order takerBuy =
                    createLimitOrder(
                            2L,
                            UUID.randomUUID(),
                            OrderSide.BUY,
                            50_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE);
            MatchResult result = engine.processOrder(takerBuy);

            // Both were triggered
            assertThat(result.triggeredEvents()).hasSize(2);
            // Arrival timestamp 100 (stopBuy) came before arrival timestamp 200 (stopSell)
            assertThat(result.triggeredEvents().get(0).side()).isEqualTo(OrderSide.BUY);
            assertThat(result.triggeredEvents().get(1).side()).isEqualTo(OrderSide.SELL);
        }
    }

    @Nested
    @DisplayName("traceId propagation and external order lookup")
    class TraceAndLookupTests {

        @Test
        @DisplayName("propagates traceId into TradeExecutedEvent and OrderTriggeredEvent")
        void propagatesTraceIdIntoTradeAndTriggeredEvents() {
            UUID stopUser = UUID.randomUUID();
            UUID stopExtId = UUID.randomUUID();
            Order stopBuy =
                    Order.stopLimit(
                            10L,
                            stopExtId,
                            stopUser,
                            SYMBOL,
                            OrderSide.BUY,
                            51_000 * FixedPoint.SCALE,
                            50_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE,
                            100L);
            engine.processOrder(stopBuy, "trace-stop");

            assertThat(engine.containsOrder(stopExtId)).isTrue();
            assertThat(engine.findOrder(stopExtId)).isSameAs(stopBuy);

            Order makerAsk =
                    createOrder(
                            1L,
                            UUID.randomUUID(),
                            OrderSide.SELL,
                            50_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE,
                            TimeInForce.GTC,
                            OrderStatus.NEW,
                            200L);
            engine.processOrder(makerAsk, "trace-maker");
            assertThat(engine.containsOrder(makerAsk.getExternalOrderId())).isTrue();
            assertThat(engine.findOrder(makerAsk.getExternalOrderId())).isSameAs(makerAsk);

            Order takerBuy =
                    createOrder(
                            2L,
                            UUID.randomUUID(),
                            OrderSide.BUY,
                            50_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE,
                            TimeInForce.GTC,
                            OrderStatus.NEW,
                            300L);
            MatchResult result = engine.processOrder(takerBuy, "trace-taker-42");

            assertThat(result.trades()).hasSize(1);
            assertThat(result.trades().get(0).traceId()).isEqualTo("trace-taker-42");
            assertThat(result.triggeredEvents()).hasSize(1);
            assertThat(result.triggeredEvents().get(0).traceId()).isEqualTo("trace-taker-42");
            assertThat(engine.containsOrder(makerAsk.getExternalOrderId())).isFalse();
            assertThat(engine.findOrder(makerAsk.getExternalOrderId())).isNull();
            assertThat(engine.containsOrder(null)).isFalse();
            assertThat(engine.findOrder(null)).isNull();
        }
    }

    @Nested
    @DisplayName("Execution Price Bound & Stop-Limit Cascade Termination")
    class ExecutionBoundAndCascadeTests {

        @Test
        @DisplayName("BUY MARKET stops sweeping when ask price exceeds executionPriceBound")
        void buyMarketStopsAtExecutionPriceBound() {
            engine.processOrder(
                    createOrder(
                            1L,
                            UUID.randomUUID(),
                            OrderSide.SELL,
                            50_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE,
                            TimeInForce.GTC,
                            OrderStatus.NEW,
                            100L));
            engine.processOrder(
                    createOrder(
                            2L,
                            UUID.randomUUID(),
                            OrderSide.SELL,
                            52_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE,
                            TimeInForce.GTC,
                            OrderStatus.NEW,
                            101L));

            // BBO slippage collar (+5%) allows up to 52,500, but executionPriceBound caps at
            // 51,000.
            Order marketBuy =
                    Order.market(
                            3L,
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            SYMBOL,
                            OrderSide.BUY,
                            2 * FixedPoint.SCALE,
                            102L,
                            51_000 * FixedPoint.SCALE);
            MatchResult result = engine.processOrder(marketBuy);

            assertThat(result.trades()).hasSize(1);
            assertThat(result.trades().get(0).price()).isEqualByComparingTo("50000");
            assertThat(marketBuy.getStatus()).isEqualTo(OrderStatus.EXPIRED);
            assertThat(marketBuy.getRemainingQuantity()).isEqualTo(FixedPoint.SCALE);
        }

        @Test
        @DisplayName("SELL MARKET rejects when best bid is below executionPriceBound")
        void sellMarketRejectsWhenBestBidBelowBound() {
            engine.processOrder(
                    createOrder(
                            1L,
                            UUID.randomUUID(),
                            OrderSide.BUY,
                            48_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE,
                            TimeInForce.GTC,
                            OrderStatus.NEW,
                            100L));

            Order marketSell =
                    Order.market(
                            2L,
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            SYMBOL,
                            OrderSide.SELL,
                            FixedPoint.SCALE,
                            101L,
                            49_000 * FixedPoint.SCALE);
            MatchResult result = engine.processOrder(marketSell);

            assertThat(result.trades()).isEmpty();
            assertThat(marketSell.getStatus()).isEqualTo(OrderStatus.REJECTED);
        }

        @Test
        @DisplayName("Triggered STOP_LIMIT IOC order records EXPIRED in terminatedTriggeredOrders")
        void triggeredStopLimitIocRecordsExpired() {
            Order stopBuyIoc =
                    Order.stopLimit(
                            10L,
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            SYMBOL,
                            OrderSide.BUY,
                            51_000 * FixedPoint.SCALE,
                            50_000 * FixedPoint.SCALE,
                            2 * FixedPoint.SCALE,
                            TimeInForce.IOC,
                            100L);
            engine.processOrder(stopBuyIoc);

            // Only 1.0 BTC rests @ 50,000; trade of 0.5 BTC crosses stopPrice, leaving 0.5 BTC for
            // triggered IOC (which expires with 1.5 BTC remaining).
            engine.processOrder(
                    createOrder(
                            1L,
                            UUID.randomUUID(),
                            OrderSide.SELL,
                            50_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE,
                            TimeInForce.GTC,
                            OrderStatus.NEW,
                            200L));
            MatchResult result =
                    engine.processOrder(
                            createOrder(
                                    2L,
                                    UUID.randomUUID(),
                                    OrderSide.BUY,
                                    50_000 * FixedPoint.SCALE,
                                    FixedPoint.SCALE / 2,
                                    TimeInForce.GTC,
                                    OrderStatus.NEW,
                                    300L));

            assertThat(result.triggeredEvents()).hasSize(1);
            assertThat(result.triggeredEvents().get(0).timeInForce()).isEqualTo(TimeInForce.IOC);
            assertThat(result.terminatedTriggeredOrders()).hasSize(1);
            Order terminated = result.terminatedTriggeredOrders().get(0);
            assertThat(terminated.getStatus()).isEqualTo(OrderStatus.EXPIRED);
            assertThat(terminated.getFilledQuantity()).isEqualTo(FixedPoint.SCALE / 2);
            assertThat(terminated.getRemainingQuantity()).isEqualTo((3 * FixedPoint.SCALE) / 2);
        }
    }
}
