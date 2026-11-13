package com.cryptoexchange.trading.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.event.TradeExecutedEvent;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.common.util.FixedPoint;
import com.cryptoexchange.trading.orderbook.Order;
import com.cryptoexchange.trading.orderbook.OrderBook;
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
}
