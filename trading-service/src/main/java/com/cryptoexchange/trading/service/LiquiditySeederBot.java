package com.cryptoexchange.trading.service;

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
import com.cryptoexchange.trading.util.SymbolNormalizer;
import com.github.f4b6a3.uuid.UuidCreator;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Scheduled liquidity seeder bot that reads Binance reference prices from Redis ({@code
 * ticker:{symbol}}), cancels stale resting bot orders, and places layered buy/sell limit orders
 * around the reference mid-price through the standard matching engine pipeline.
 */
@Component
public class LiquiditySeederBot {

    private static final Logger log = LoggerFactory.getLogger(LiquiditySeederBot.class);

    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);
    private static final int SPREAD_SCALE = 10;
    private static final Set<OrderStatus> ACTIVE_ORDER_STATUSES =
            EnumSet.of(OrderStatus.PENDING_NEW, OrderStatus.NEW, OrderStatus.PARTIALLY_FILLED);

    private static final String METRIC_PLACED = "trading.liquidity_bot.orders_placed";
    private static final String METRIC_CANCELLED = "trading.liquidity_bot.orders_cancelled";
    private static final String METRIC_ERRORS = "trading.liquidity_bot.errors";
    private static final String TAG_SYMBOL = "symbol";
    private static final String TAG_SIDE = "side";

    private final LiquidityBotProperties properties;
    private final ReferencePriceProvider referencePriceProvider;
    private final TradingPairRepository tradingPairRepository;
    private final OrderRepository orderRepository;
    private final OrderPlacementService orderPlacementService;
    private final OrderCancellationService orderCancellationService;
    private final MeterRegistry meterRegistry;
    private final AtomicBoolean running = new AtomicBoolean(false);

    public LiquiditySeederBot(
            LiquidityBotProperties properties,
            ReferencePriceProvider referencePriceProvider,
            TradingPairRepository tradingPairRepository,
            OrderRepository orderRepository,
            OrderPlacementService orderPlacementService,
            OrderCancellationService orderCancellationService,
            Optional<MeterRegistry> meterRegistry) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.referencePriceProvider =
                Objects.requireNonNull(
                        referencePriceProvider, "referencePriceProvider must not be null");
        this.tradingPairRepository =
                Objects.requireNonNull(
                        tradingPairRepository, "tradingPairRepository must not be null");
        this.orderRepository =
                Objects.requireNonNull(orderRepository, "orderRepository must not be null");
        this.orderPlacementService =
                Objects.requireNonNull(
                        orderPlacementService, "orderPlacementService must not be null");
        this.orderCancellationService =
                Objects.requireNonNull(
                        orderCancellationService, "orderCancellationService must not be null");
        this.meterRegistry =
                Objects.requireNonNull(meterRegistry, "meterRegistry must not be null")
                        .orElse(null);
    }

    /**
     * Periodically refreshes bot liquidity across all configured (or active) trading pairs: reads
     * reference price, cancels stale orders, and places layered bid/ask limit orders.
     */
    @Scheduled(fixedDelayString = "${trading.liquidity-bot.refresh-interval-ms:30000}")
    public void refreshLiquidity() {
        if (!properties.enabled()) {
            return;
        }
        if (!running.compareAndSet(false, true)) {
            log.debug("Skipping liquidity refresh cycle because a previous cycle is still active");
            return;
        }
        try {
            List<TradingPair> targetPairs = resolveTargetPairs();
            for (TradingPair pair : targetPairs) {
                try {
                    refreshPair(pair);
                } catch (RuntimeException ex) {
                    log.warn(
                            "Unexpected error refreshing liquidity for {}: {}",
                            pair.getSymbol(),
                            ex.getMessage(),
                            ex);
                    recordError(pair.getSymbol());
                }
            }
        } finally {
            running.set(false);
        }
    }

    private List<TradingPair> resolveTargetPairs() {
        if (properties.symbols().isEmpty()) {
            return tradingPairRepository.findByStatusOrderBySymbolAsc(TradingPairStatus.TRADING);
        }
        List<TradingPair> pairs = new ArrayList<>(properties.symbols().size());
        for (String configured : properties.symbols()) {
            String normalized = SymbolNormalizer.normalize(configured);
            tradingPairRepository
                    .findBySymbol(normalized)
                    .ifPresentOrElse(
                            pair -> {
                                if (pair.getStatus() == TradingPairStatus.TRADING) {
                                    pairs.add(pair);
                                } else {
                                    log.warn(
                                            "Skipping liquidity seeding for non-TRADING pair {} [status={}]",
                                            normalized,
                                            pair.getStatus());
                                }
                            },
                            () ->
                                    log.warn(
                                            "Skipping liquidity seeding for unknown trading pair {}",
                                            normalized));
        }
        return pairs;
    }

    private void refreshPair(TradingPair pair) {
        Symbol symbol = Symbol.of(pair.getSymbol());
        ReferencePriceSnapshot reference;
        try {
            reference = referencePriceProvider.getReferencePrice(symbol);
        } catch (BusinessException ex) {
            log.warn(
                    "Skipping liquidity refresh for {}: reference price unavailable ({})",
                    symbol.value(),
                    ex.getMessage());
            recordError(symbol.value());
            return;
        }

        BigDecimal midPrice = reference.lastPrice();
        BigDecimal stepSize = pair.getStepSize().stripTrailingZeros();
        BigDecimal quantity = snapDown(properties.resolveOrderSize(symbol.value()), stepSize);
        if (!isValidQuantity(quantity, pair)) {
            log.warn(
                    "Skipping liquidity refresh for {}: snapped orderSize {} violates pair quantity bounds [{}, {}]",
                    symbol.value(),
                    quantity,
                    pair.getMinQuantity(),
                    pair.getMaxQuantity());
            recordError(symbol.value());
            return;
        }

        String traceId = "bot-" + UuidCreator.getTimeOrderedEpoch();
        if (!cancelStaleOrders(symbol, traceId)) {
            log.info(
                    "Deferring new liquidity placement for {} until in-flight PENDING_NEW orders settle",
                    symbol.value());
            return;
        }
        placeLayeredOrders(pair, symbol, midPrice, quantity, traceId);
    }

    private boolean cancelStaleOrders(Symbol symbol, String traceId) {
        List<OrderEntity> activeOrders =
                orderRepository.findByUserIdAndSymbolAndStatusIn(
                        properties.botUserId(), symbol.value(), ACTIVE_ORDER_STATUSES);
        boolean hasInFlightPendingNew = false;
        for (OrderEntity order : activeOrders) {
            if (order.getStatus() == OrderStatus.PENDING_NEW) {
                hasInFlightPendingNew = true;
                log.debug(
                        "Deferring cancel for in-flight PENDING_NEW bot order {} on {}",
                        order.getId(),
                        symbol.value());
                continue;
            }
            try {
                orderCancellationService.cancelOrder(
                        properties.botUserId(), order.getId(), traceId);
                recordCancelled(symbol.value());
            } catch (BusinessException ex) {
                log.debug(
                        "Could not cancel stale bot order {} on {}: {}",
                        order.getId(),
                        symbol.value(),
                        ex.getMessage());
            } catch (RuntimeException ex) {
                log.warn(
                        "Failed cancelling stale bot order {} on {}: {}",
                        order.getId(),
                        symbol.value(),
                        ex.getMessage());
                recordError(symbol.value());
            }
        }
        return !hasInFlightPendingNew;
    }

    private void placeLayeredOrders(
            TradingPair pair,
            Symbol symbol,
            BigDecimal midPrice,
            BigDecimal quantity,
            String traceId) {
        BigDecimal tickSize = pair.getTickSize().stripTrailingZeros();
        BigDecimal spreadFraction =
                properties.spreadPercent().divide(ONE_HUNDRED, SPREAD_SCALE, RoundingMode.HALF_UP);

        for (int layer = 1; layer <= properties.layers(); layer++) {
            BigDecimal offset = spreadFraction.multiply(BigDecimal.valueOf(layer));

            if (offset.compareTo(BigDecimal.ONE) < 0) {
                BigDecimal rawBid = midPrice.multiply(BigDecimal.ONE.subtract(offset));
                BigDecimal bidPrice = snapDown(rawBid, tickSize);
                if (bidPrice.compareTo(midPrice) >= 0) {
                    bidPrice = bidPrice.subtract(tickSize);
                }
                placeSideLayer(pair, symbol, OrderSide.BUY, bidPrice, quantity, layer, traceId);
            } else {
                log.warn(
                        "Skipping BUY layer {} for {}: spread offset {} >= 100%",
                        layer, symbol.value(), offset);
            }

            BigDecimal rawAsk = midPrice.multiply(BigDecimal.ONE.add(offset));
            BigDecimal askPrice = snapUp(rawAsk, tickSize);
            if (askPrice.compareTo(midPrice) <= 0) {
                askPrice = askPrice.add(tickSize);
            }
            placeSideLayer(pair, symbol, OrderSide.SELL, askPrice, quantity, layer, traceId);
        }
    }

    private void placeSideLayer(
            TradingPair pair,
            Symbol symbol,
            OrderSide side,
            BigDecimal price,
            BigDecimal quantity,
            int layer,
            String traceId) {
        if (isValidPriceAndNotional(price, quantity, pair)) {
            placeLimitOrder(symbol, side, price, quantity, layer, traceId);
        } else {
            log.warn(
                    "Skipping {} layer {} for {}: price {} or notional violates pair limits",
                    side,
                    layer,
                    symbol.value(),
                    price);
        }
    }

    private void placeLimitOrder(
            Symbol symbol,
            OrderSide side,
            BigDecimal price,
            BigDecimal quantity,
            int layer,
            String traceId) {
        String clientOrderId =
                "bot-"
                        + symbol.value()
                        + "-"
                        + side.name()
                        + "-L"
                        + layer
                        + "-"
                        + UuidCreator.getTimeOrderedEpoch();
        PlaceOrderRequest request =
                new PlaceOrderRequest(
                        symbol.value(),
                        side,
                        OrderType.LIMIT,
                        quantity,
                        price,
                        null,
                        TimeInForce.GTC,
                        clientOrderId);
        try {
            orderPlacementService.placeOrder(properties.botUserId(), request, traceId);
            recordPlaced(symbol.value(), side);
        } catch (RuntimeException ex) {
            log.warn(
                    "Failed placing bot {} LIMIT order on {} layer {} [price={}, qty={}]: {}",
                    side,
                    symbol.value(),
                    layer,
                    price.toPlainString(),
                    quantity.toPlainString(),
                    ex.getMessage());
            recordError(symbol.value());
        }
    }

    private static BigDecimal snapDown(BigDecimal value, BigDecimal increment) {
        return value.divide(increment, 0, RoundingMode.FLOOR).multiply(increment);
    }

    private static BigDecimal snapUp(BigDecimal value, BigDecimal increment) {
        return value.divide(increment, 0, RoundingMode.CEILING).multiply(increment);
    }

    private static boolean isValidQuantity(BigDecimal quantity, TradingPair pair) {
        if (quantity.compareTo(BigDecimal.ZERO) <= 0) {
            return false;
        }
        if (quantity.compareTo(pair.getMinQuantity()) < 0) {
            return false;
        }
        return pair.getMaxQuantity() == null || quantity.compareTo(pair.getMaxQuantity()) <= 0;
    }

    private static boolean isValidPriceAndNotional(
            BigDecimal price, BigDecimal quantity, TradingPair pair) {
        if (price.compareTo(BigDecimal.ZERO) <= 0) {
            return false;
        }
        if (pair.getMinPrice() != null && price.compareTo(pair.getMinPrice()) < 0) {
            return false;
        }
        if (pair.getMaxPrice() != null && price.compareTo(pair.getMaxPrice()) > 0) {
            return false;
        }
        BigDecimal notional = price.multiply(quantity);
        return notional.compareTo(pair.getMinNotional()) >= 0;
    }

    private void recordPlaced(String symbol, OrderSide side) {
        if (meterRegistry != null) {
            meterRegistry
                    .counter(METRIC_PLACED, TAG_SYMBOL, symbol, TAG_SIDE, side.name())
                    .increment();
        }
    }

    private void recordCancelled(String symbol) {
        if (meterRegistry != null) {
            meterRegistry.counter(METRIC_CANCELLED, TAG_SYMBOL, symbol).increment();
        }
    }

    private void recordError(String symbol) {
        if (meterRegistry != null) {
            meterRegistry.counter(METRIC_ERRORS, TAG_SYMBOL, symbol).increment();
        }
    }
}
