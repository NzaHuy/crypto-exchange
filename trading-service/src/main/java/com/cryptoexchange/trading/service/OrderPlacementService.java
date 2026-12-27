package com.cryptoexchange.trading.service;

import com.cryptoexchange.common.command.PlaceOrderCommand;
import com.cryptoexchange.common.dto.ReleaseBalanceRequest;
import com.cryptoexchange.common.dto.ReserveBalanceRequest;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.exception.BusinessException;
import com.cryptoexchange.common.exception.DuplicateResourceException;
import com.cryptoexchange.common.exception.ResourceNotFoundException;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.common.util.FixedPoint;
import com.cryptoexchange.trading.client.WalletClient;
import com.cryptoexchange.trading.domain.OrderEntity;
import com.cryptoexchange.trading.domain.OutboxEvent;
import com.cryptoexchange.trading.domain.TradingPair;
import com.cryptoexchange.trading.domain.TradingPairStatus;
import com.cryptoexchange.trading.dto.OrderResponse;
import com.cryptoexchange.trading.dto.PlaceOrderRequest;
import com.cryptoexchange.trading.metrics.TradingMetrics;
import com.cryptoexchange.trading.repository.OrderRepository;
import com.cryptoexchange.trading.repository.OutboxEventRepository;
import com.cryptoexchange.trading.repository.TradingPairRepository;
import com.cryptoexchange.trading.util.SymbolNormalizer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.f4b6a3.uuid.UuidCreator;
import io.micrometer.tracing.Tracer;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Orchestrates spot order placement: trading-pair precision validation, synchronous pre-trade
 * balance reservation in Wallet Service, atomic persistence of the order and its transactional
 * outbox command, and best-effort compensating balance release on post-reserve persistence failure.
 */
@Service
public class OrderPlacementService {

    private static final Logger log = LoggerFactory.getLogger(OrderPlacementService.class);
    private static final int MAX_WALLET_SCALE = 8;
    private static final String EVENT_TYPE_PLACE_ORDER = "PLACE_ORDER";
    private static final String CLIENT_ORDER_ID_UNIQUE_INDEX = "uq_orders_user_client_order_id";

    private final TradingPairRepository tradingPairRepository;
    private final OrderRepository orderRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final WalletClient walletClient;
    private final PriceProtectionService priceProtectionService;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;
    private final Tracer tracer;
    private final TradingMetrics tradingMetrics;

    public OrderPlacementService(
            TradingPairRepository tradingPairRepository,
            OrderRepository orderRepository,
            OutboxEventRepository outboxEventRepository,
            WalletClient walletClient,
            PriceProtectionService priceProtectionService,
            TransactionTemplate transactionTemplate,
            ObjectMapper objectMapper,
            Optional<Tracer> tracer,
            TradingMetrics tradingMetrics) {
        this.tradingPairRepository = tradingPairRepository;
        this.orderRepository = orderRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.walletClient = walletClient;
        this.priceProtectionService = priceProtectionService;
        this.transactionTemplate = transactionTemplate;
        this.objectMapper = objectMapper.copy();
        this.tracer = tracer.orElse(null);
        this.tradingMetrics =
                Objects.requireNonNull(tradingMetrics, "tradingMetrics must not be null");
    }

    /**
     * Validates an order request, reserves funds synchronously in Wallet Service, and atomically
     * persists the order in PENDING_NEW status alongside a PLACE_ORDER outbox event.
     *
     * @param userId authenticated owner UUID
     * @param request validated order placement payload
     * @param traceId distributed tracing identifier
     * @return created order representation in PENDING_NEW status
     */
    public OrderResponse placeOrder(UUID userId, PlaceOrderRequest request, String traceId) {
        TimeInForce resolvedTif = resolveTimeInForce(request);
        Symbol symbol = Symbol.of(SymbolNormalizer.normalize(request.symbol()));
        TradingPair pair = loadActiveTradingPair(symbol);

        BigDecimal executionPriceBound = null;
        BigDecimal reservePrice;
        if (request.type() == OrderType.MARKET) {
            validateFixedPointRange("quantity", request.quantity());
            validateQuantity(request.quantity(), pair);
            checkDuplicateClientOrderId(userId, request.clientOrderId());

            PriceCollar collar = priceProtectionService.resolveMarketOrderCollar(symbol);
            validateMinNotional(collar.referencePrice().multiply(request.quantity()), pair);
            executionPriceBound = resolveMarketExecutionPriceBound(request.side(), collar);
            reservePrice = executionPriceBound;
        } else {
            validateOrderAgainstPair(request, pair);
            checkDuplicateClientOrderId(userId, request.clientOrderId());
            priceProtectionService.validateOrderPrice(
                    symbol, request.type(), request.price(), request.stopPrice());
            reservePrice = request.price();
        }

        UUID orderId = UuidCreator.getTimeOrderedEpoch();
        String reserveAsset =
                request.side() == OrderSide.BUY ? pair.getQuoteAsset() : pair.getBaseAsset();
        BigDecimal reserveAmount =
                request.side() == OrderSide.BUY
                        ? computeBuyReserveAmount(reservePrice, request.quantity())
                        : normalizeReserveAmount(request.quantity());

        ReserveBalanceRequest reserveRequest =
                new ReserveBalanceRequest(userId, orderId, reserveAsset, reserveAmount);
        walletClient.reserve(reserveRequest);

        OrderCreationContext context =
                new OrderCreationContext(
                        orderId,
                        userId,
                        symbol,
                        request,
                        resolvedTif,
                        executionPriceBound,
                        traceId,
                        reserveRequest);
        OrderEntity savedOrder = persistOrderAndOutbox(context);
        tradingMetrics.recordOrderCreated(symbol, request.side(), request.type());
        return OrderResponse.from(savedOrder);
    }

    private static TimeInForce resolveTimeInForce(PlaceOrderRequest request) {
        try {
            return request.type()
                    .validatePlacement(request.price(), request.stopPrice(), request.timeInForce());
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, ex.getMessage());
        }
    }

    private TradingPair loadActiveTradingPair(Symbol symbol) {
        TradingPair pair =
                tradingPairRepository
                        .findBySymbol(symbol.value())
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                ErrorCode.TRADING_PAIR_NOT_FOUND,
                                                "Trading pair not found: " + symbol.value()));
        if (pair.getStatus() != TradingPairStatus.TRADING) {
            throw new BusinessException(
                    ErrorCode.MARKET_CLOSED, "Trading pair is currently halted: " + symbol.value());
        }
        return pair;
    }

    private static void validateOrderAgainstPair(PlaceOrderRequest request, TradingPair pair) {
        validateFixedPointRange("quantity", request.quantity());
        validateFixedPointRange("price", request.price());
        if (request.stopPrice() != null) {
            validateFixedPointRange("stopPrice", request.stopPrice());
        }

        validateQuantity(request.quantity(), pair);
        validatePrice("price", request.price(), pair);
        if (request.stopPrice() != null) {
            validatePrice("stopPrice", request.stopPrice(), pair);
        }

        validateMinNotional(request.price().multiply(request.quantity()), pair);
    }

    private static void validateMinNotional(BigDecimal notional, TradingPair pair) {
        if (notional.compareTo(pair.getMinNotional()) < 0) {
            throw new BusinessException(
                    ErrorCode.INVALID_INPUT,
                    "Order notional "
                            + notional.toPlainString()
                            + " is below minimum notional "
                            + pair.getMinNotional().stripTrailingZeros().toPlainString());
        }
    }

    static BigDecimal resolveMarketExecutionPriceBound(OrderSide side, PriceCollar collar) {
        BigDecimal rawBound = side == OrderSide.BUY ? collar.maxPrice() : collar.minPrice();
        RoundingMode roundingMode =
                side == OrderSide.BUY ? RoundingMode.CEILING : RoundingMode.FLOOR;
        BigDecimal normalized = normalizeWithRounding(rawBound, roundingMode);
        if (normalized.signum() <= 0) {
            throw new BusinessException(
                    ErrorCode.INVALID_INPUT,
                    "Computed market execution price bound must be positive");
        }
        validateFixedPointRange("executionPriceBound", normalized);
        return normalized;
    }

    private static void validateFixedPointRange(String fieldName, BigDecimal value) {
        try {
            FixedPoint.fromBigDecimal(value);
        } catch (IllegalArgumentException | ArithmeticException ex) {
            throw new BusinessException(
                    ErrorCode.INVALID_INPUT, fieldName + " is out of representable range or scale");
        }
    }

    private static void validateQuantity(BigDecimal quantity, TradingPair pair) {
        if (quantity.compareTo(pair.getMinQuantity()) < 0) {
            throw new BusinessException(
                    ErrorCode.INVALID_INPUT,
                    "Quantity must be at least "
                            + pair.getMinQuantity().stripTrailingZeros().toPlainString());
        }
        if (pair.getMaxQuantity() != null && quantity.compareTo(pair.getMaxQuantity()) > 0) {
            throw new BusinessException(
                    ErrorCode.INVALID_INPUT,
                    "Quantity must not exceed "
                            + pair.getMaxQuantity().stripTrailingZeros().toPlainString());
        }
        if (quantity.remainder(pair.getStepSize()).compareTo(BigDecimal.ZERO) != 0) {
            throw new BusinessException(
                    ErrorCode.INVALID_QUANTITY_STEP_SIZE,
                    "Quantity must be a multiple of step size "
                            + pair.getStepSize().stripTrailingZeros().toPlainString());
        }
    }

    private static void validatePrice(String fieldName, BigDecimal price, TradingPair pair) {
        if (pair.getMinPrice() != null && price.compareTo(pair.getMinPrice()) < 0) {
            throw new BusinessException(
                    ErrorCode.INVALID_INPUT,
                    fieldName
                            + " must be at least "
                            + pair.getMinPrice().stripTrailingZeros().toPlainString());
        }
        if (pair.getMaxPrice() != null && price.compareTo(pair.getMaxPrice()) > 0) {
            throw new BusinessException(
                    ErrorCode.INVALID_INPUT,
                    fieldName
                            + " must not exceed "
                            + pair.getMaxPrice().stripTrailingZeros().toPlainString());
        }
        if (price.remainder(pair.getTickSize()).compareTo(BigDecimal.ZERO) != 0) {
            throw new BusinessException(
                    ErrorCode.INVALID_PRICE_TICK_SIZE,
                    fieldName
                            + " must be a multiple of tick size "
                            + pair.getTickSize().stripTrailingZeros().toPlainString());
        }
    }

    private void checkDuplicateClientOrderId(UUID userId, String clientOrderId) {
        if (clientOrderId != null
                && orderRepository.existsByUserIdAndClientOrderId(userId, clientOrderId)) {
            throw new DuplicateResourceException(
                    ErrorCode.DUPLICATE_RESOURCE,
                    "Order with clientOrderId already exists: " + clientOrderId);
        }
    }

    static BigDecimal computeBuyReserveAmount(BigDecimal price, BigDecimal quantity) {
        return normalizeReserveAmount(price.multiply(quantity));
    }

    static BigDecimal normalizeReserveAmount(BigDecimal raw) {
        return normalizeWithRounding(raw, RoundingMode.CEILING);
    }

    private static BigDecimal normalizeWithRounding(BigDecimal raw, RoundingMode roundingMode) {
        BigDecimal stripped = raw.stripTrailingZeros();
        if (stripped.scale() < 0) {
            return stripped.setScale(0, RoundingMode.UNNECESSARY);
        }
        if (stripped.scale() > MAX_WALLET_SCALE) {
            return stripped.setScale(MAX_WALLET_SCALE, roundingMode);
        }
        return stripped;
    }

    private OrderEntity persistOrderAndOutbox(OrderCreationContext ctx) {
        Instant now = Instant.now();
        UUID commandId = UuidCreator.getTimeOrderedEpoch();
        PlaceOrderRequest request = ctx.request();

        OrderEntity orderEntity =
                new OrderEntity(
                        ctx.orderId(),
                        request.clientOrderId(),
                        ctx.userId(),
                        ctx.symbol().value(),
                        request.side(),
                        request.type(),
                        ctx.resolvedTif(),
                        request.price(),
                        request.quantity(),
                        request.stopPrice(),
                        OrderStatus.PENDING_NEW,
                        now,
                        now);

        PlaceOrderCommand command =
                new PlaceOrderCommand(
                        commandId,
                        now,
                        ctx.traceId(),
                        ctx.orderId(),
                        ctx.userId(),
                        request.clientOrderId(),
                        ctx.symbol(),
                        request.side(),
                        request.type(),
                        request.price(),
                        request.quantity(),
                        ctx.resolvedTif(),
                        request.stopPrice(),
                        ctx.executionPriceBound());

        OutboxEvent outboxEvent =
                OrderOutboxFactory.forCommand(
                        command, EVENT_TYPE_PLACE_ORDER, objectMapper, tracer);

        try {
            OrderEntity saved =
                    transactionTemplate.execute(
                            status -> {
                                OrderEntity persisted = orderRepository.saveAndFlush(orderEntity);
                                outboxEventRepository.save(outboxEvent);
                                return persisted;
                            });
            if (saved == null) {
                throw new IllegalStateException("Order persistence transaction returned null");
            }
            return saved;
        } catch (DataIntegrityViolationException ex) {
            compensateWalletReserve(ctx.reserveRequest(), ex);
            if (request.clientOrderId() != null && isClientOrderIdConstraintViolation(ex)) {
                throw new DuplicateResourceException(
                        ErrorCode.DUPLICATE_RESOURCE,
                        "Order with clientOrderId already exists: " + request.clientOrderId());
            }
            throw ex;
        } catch (RuntimeException ex) {
            compensateWalletReserve(ctx.reserveRequest(), ex);
            throw ex;
        }
    }

    private void compensateWalletReserve(
            ReserveBalanceRequest reserveRequest, RuntimeException persistenceException) {
        try {
            walletClient.release(
                    new ReleaseBalanceRequest(
                            reserveRequest.userId(),
                            reserveRequest.orderId(),
                            reserveRequest.asset(),
                            reserveRequest.amount()));
            log.warn(
                    "Compensating wallet balance release succeeded after persistence failure"
                            + " [orderId={}, userId={}, asset={}, amount={}]",
                    reserveRequest.orderId(),
                    reserveRequest.userId(),
                    reserveRequest.asset().code(),
                    reserveRequest.amount().toPlainString());
        } catch (RuntimeException releaseEx) {
            log.error(
                    "RECONCILIATION_REQUIRED: Compensating wallet release failed after order"
                            + " persistence error [orderId={}, userId={}, asset={}, amount={}]",
                    reserveRequest.orderId(),
                    reserveRequest.userId(),
                    reserveRequest.asset().code(),
                    reserveRequest.amount().toPlainString(),
                    releaseEx);
            log.debug("Original order persistence failure", persistenceException);
        }
    }

    private static boolean isClientOrderIdConstraintViolation(Throwable ex) {
        Throwable current = ex;
        while (current != null) {
            String message = current.getMessage();
            if (message != null
                    && message.toLowerCase(Locale.ROOT).contains(CLIENT_ORDER_ID_UNIQUE_INDEX)) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private record OrderCreationContext(
            UUID orderId,
            UUID userId,
            Symbol symbol,
            PlaceOrderRequest request,
            TimeInForce resolvedTif,
            BigDecimal executionPriceBound,
            String traceId,
            ReserveBalanceRequest reserveRequest) {}
}
