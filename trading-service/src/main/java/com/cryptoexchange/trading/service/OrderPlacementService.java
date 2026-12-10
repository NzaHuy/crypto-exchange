package com.cryptoexchange.trading.service;

import com.cryptoexchange.common.command.PlaceOrderCommand;
import com.cryptoexchange.common.constant.KafkaTopicConstants;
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
import com.cryptoexchange.trading.client.WalletClient;
import com.cryptoexchange.trading.domain.OrderEntity;
import com.cryptoexchange.trading.domain.OutboxEvent;
import com.cryptoexchange.trading.domain.TradingPair;
import com.cryptoexchange.trading.domain.TradingPairStatus;
import com.cryptoexchange.trading.dto.OrderResponse;
import com.cryptoexchange.trading.dto.PlaceOrderRequest;
import com.cryptoexchange.trading.repository.OrderRepository;
import com.cryptoexchange.trading.repository.OutboxEventRepository;
import com.cryptoexchange.trading.repository.TradingPairRepository;
import com.cryptoexchange.trading.util.SymbolNormalizer;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.f4b6a3.uuid.UuidCreator;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Orchestrates spot order placement: trading-pair precision validation, synchronous pre-trade
 * balance reservation in Wallet Service, and atomic persistence of the order and its transactional
 * outbox command.
 */
@Service
public class OrderPlacementService {

    private static final Logger log = LoggerFactory.getLogger(OrderPlacementService.class);
    private static final int MAX_WALLET_SCALE = 8;
    private static final String AGGREGATE_TYPE_ORDER = "ORDER";
    private static final String EVENT_TYPE_PLACE_ORDER = "PLACE_ORDER";

    private final TradingPairRepository tradingPairRepository;
    private final OrderRepository orderRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final WalletClient walletClient;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;

    public OrderPlacementService(
            TradingPairRepository tradingPairRepository,
            OrderRepository orderRepository,
            OutboxEventRepository outboxEventRepository,
            WalletClient walletClient,
            TransactionTemplate transactionTemplate,
            ObjectMapper objectMapper) {
        this.tradingPairRepository = tradingPairRepository;
        this.orderRepository = orderRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.walletClient = walletClient;
        this.transactionTemplate = transactionTemplate;
        this.objectMapper = objectMapper.copy();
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
        if (request.type() == OrderType.MARKET) {
            throw new BusinessException(
                    ErrorCode.INVALID_INPUT, "MARKET orders are not yet supported");
        }

        TimeInForce resolvedTif = resolveTimeInForce(request);
        String normalizedSymbol = SymbolNormalizer.normalize(request.symbol());
        TradingPair pair = loadActiveTradingPair(normalizedSymbol);

        validateOrderAgainstPair(request, pair);
        checkDuplicateClientOrderId(userId, request.clientOrderId());

        UUID orderId = UuidCreator.getTimeOrderedEpoch();
        String reserveAsset =
                request.side() == OrderSide.BUY ? pair.getQuoteAsset() : pair.getBaseAsset();
        BigDecimal reserveAmount =
                request.side() == OrderSide.BUY
                        ? computeBuyReserveAmount(request.price(), request.quantity())
                        : normalizeReserveAmount(request.quantity());

        ReserveBalanceRequest reserveRequest =
                new ReserveBalanceRequest(userId, orderId, reserveAsset, reserveAmount);
        walletClient.reserve(reserveRequest);

        OrderEntity savedOrder =
                persistOrderAndOutbox(
                        orderId,
                        userId,
                        request,
                        normalizedSymbol,
                        resolvedTif,
                        traceId,
                        reserveRequest);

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

    private TradingPair loadActiveTradingPair(String symbol) {
        TradingPair pair =
                tradingPairRepository
                        .findBySymbol(symbol)
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                ErrorCode.TRADING_PAIR_NOT_FOUND,
                                                "Trading pair not found: " + symbol));
        if (pair.getStatus() != TradingPairStatus.TRADING) {
            throw new BusinessException(
                    ErrorCode.MARKET_CLOSED, "Trading pair is currently halted: " + symbol);
        }
        return pair;
    }

    private static void validateOrderAgainstPair(PlaceOrderRequest request, TradingPair pair) {
        validateQuantity(request.quantity(), pair);
        validatePrice("price", request.price(), pair);
        if (request.stopPrice() != null) {
            validatePrice("stopPrice", request.stopPrice(), pair);
        }

        BigDecimal notional = request.price().multiply(request.quantity());
        if (notional.compareTo(pair.getMinNotional()) < 0) {
            throw new BusinessException(
                    ErrorCode.INVALID_INPUT,
                    "Order notional "
                            + notional.toPlainString()
                            + " is below minimum notional "
                            + pair.getMinNotional().stripTrailingZeros().toPlainString());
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
        BigDecimal stripped = raw.stripTrailingZeros();
        if (stripped.scale() < 0) {
            return stripped.setScale(0, RoundingMode.UNNECESSARY);
        }
        if (stripped.scale() > MAX_WALLET_SCALE) {
            return stripped.setScale(MAX_WALLET_SCALE, RoundingMode.CEILING);
        }
        return stripped;
    }

    private OrderEntity persistOrderAndOutbox(
            UUID orderId,
            UUID userId,
            PlaceOrderRequest request,
            String normalizedSymbol,
            TimeInForce resolvedTif,
            String traceId,
            ReserveBalanceRequest reserveRequest) {
        Instant now = Instant.now();
        UUID commandId = UuidCreator.getTimeOrderedEpoch();

        OrderEntity orderEntity =
                new OrderEntity(
                        orderId,
                        request.clientOrderId(),
                        userId,
                        normalizedSymbol,
                        request.side(),
                        request.type(),
                        resolvedTif,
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
                        traceId,
                        orderId,
                        userId,
                        request.clientOrderId(),
                        Symbol.of(normalizedSymbol),
                        request.side(),
                        request.type(),
                        request.price(),
                        request.quantity(),
                        resolvedTif,
                        request.stopPrice());

        String payload = serializeCommand(command);
        OutboxEvent outboxEvent =
                new OutboxEvent(
                        commandId,
                        AGGREGATE_TYPE_ORDER,
                        orderId.toString(),
                        EVENT_TYPE_PLACE_ORDER,
                        KafkaTopicConstants.ORDER_COMMANDS,
                        normalizedSymbol,
                        payload,
                        now);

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
            log.error(
                    "RECONCILIATION_REQUIRED: Data integrity violation after wallet reserve"
                            + " succeeded [orderId={}, userId={}, asset={}, amount={}]",
                    orderId,
                    userId,
                    reserveRequest.asset().code(),
                    reserveRequest.amount().toPlainString(),
                    ex);
            if (request.clientOrderId() != null) {
                throw new DuplicateResourceException(
                        ErrorCode.DUPLICATE_RESOURCE,
                        "Order with clientOrderId already exists: " + request.clientOrderId());
            }
            throw ex;
        } catch (RuntimeException ex) {
            log.error(
                    "RECONCILIATION_REQUIRED: Failed to persist order/outbox after wallet reserve"
                            + " succeeded [orderId={}, userId={}, asset={}, amount={}]",
                    orderId,
                    userId,
                    reserveRequest.asset().code(),
                    reserveRequest.amount().toPlainString(),
                    ex);
            throw ex;
        }
    }

    private String serializeCommand(PlaceOrderCommand command) {
        try {
            return objectMapper.writeValueAsString(command);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize PlaceOrderCommand", ex);
        }
    }
}
