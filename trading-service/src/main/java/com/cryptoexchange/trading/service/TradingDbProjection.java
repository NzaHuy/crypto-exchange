package com.cryptoexchange.trading.service;

import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.event.DomainEvent;
import com.cryptoexchange.common.event.OrderAcceptedEvent;
import com.cryptoexchange.common.event.OrderCancelledEvent;
import com.cryptoexchange.common.event.OrderExpiredEvent;
import com.cryptoexchange.common.event.OrderRejectedEvent;
import com.cryptoexchange.common.event.OrderSpecification;
import com.cryptoexchange.common.event.OrderTerminationEvent;
import com.cryptoexchange.common.event.OrderTriggeredEvent;
import com.cryptoexchange.common.event.TradeExecutedEvent;
import com.cryptoexchange.common.event.TradeParticipant;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.common.util.FixedPoint;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TradingDbProjection {

    public static final String CONSUMER_GROUP = "trading-db-sync";

    private static final String PRESERVE_TERMINAL_STATUS =
            """
            CASE WHEN status IN ('FILLED', 'CANCELLED', 'EXPIRED', 'REJECTED')
                 THEN status ELSE ? END
            """;

    private final JdbcTemplate jdbc;

    public TradingDbProjection(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void apply(DomainEvent event) {
        if (jdbc.update(
                        """
                INSERT INTO processed_events (event_id, consumer_group)
                VALUES (?, ?)
                ON CONFLICT (event_id, consumer_group) DO NOTHING
                """,
                        event.eventId().toString(),
                        CONSUMER_GROUP)
                == 0) {
            return;
        }

        switch (event) {
            case OrderAcceptedEvent accepted ->
                    updateLifecycle(
                            accepted,
                            accepted.status() == OrderStatus.PARTIALLY_FILLED
                                    ? OrderStatus.NEW
                                    : accepted.status(),
                            accepted.timestamp(),
                            false);
            case OrderTriggeredEvent triggered ->
                    updateLifecycle(
                            triggered, activeStatus(triggered), triggered.timestamp(), true);
            case OrderCancelledEvent cancelled -> terminate(cancelled, OrderStatus.CANCELLED);
            case OrderExpiredEvent expired -> terminate(expired, OrderStatus.EXPIRED);
            case OrderRejectedEvent rejected -> terminate(rejected, OrderStatus.REJECTED);
            case TradeExecutedEvent trade -> applyTrade(trade);
            default ->
                    throw new IllegalArgumentException(
                            "Unsupported trading event " + event.getClass().getSimpleName());
        }
    }

    private static OrderStatus activeStatus(OrderTriggeredEvent event) {
        // Trigger notices precede matching. GTC rests as NEW, while trade events supply any fills.
        if (event.status() == OrderStatus.TRIGGERED && event.timeInForce() == TimeInForce.GTC) {
            return OrderStatus.NEW;
        }
        return event.status();
    }

    private void updateLifecycle(
            OrderSpecification order, OrderStatus status, Instant timestamp, boolean triggered) {
        updateOrderStatus(
                """
                CASE
                    WHEN status = 'PENDING_NEW' OR (? AND status IN ('UNTRIGGERED', 'TRIGGERED'))
                        THEN ?
                    ELSE status
                END
                """,
                order.orderId(),
                order.userId(),
                order.symbol(),
                order.side().name(),
                timestamp,
                triggered,
                status.name());
    }

    private void terminate(OrderTerminationEvent event, OrderStatus status) {
        updateOrderStatus(
                PRESERVE_TERMINAL_STATUS,
                event.orderId(),
                event.userId(),
                event.symbol(),
                event.side().name(),
                event.timestamp(),
                status.name());
    }

    private void updateOrderStatus(
            String statusExpression,
            UUID orderId,
            UUID userId,
            Symbol symbol,
            String side,
            Instant timestamp,
            Object... statusArgs) {
        Object[] params = new Object[statusArgs.length + 5];
        System.arraycopy(statusArgs, 0, params, 0, statusArgs.length);
        params[statusArgs.length] = timestamp.atOffset(ZoneOffset.UTC);
        params[statusArgs.length + 1] = orderId;
        params[statusArgs.length + 2] = userId;
        params[statusArgs.length + 3] = symbol.value();
        params[statusArgs.length + 4] = side;

        int updated =
                jdbc.update(
                        """
                UPDATE orders
                SET status = """
                                + statusExpression
                                + """
                    ,
                    updated_at = GREATEST(updated_at, ?)
                WHERE id = ? AND user_id = ? AND symbol = ? AND side = ?
                """,
                        params);
        requireOrder(updated, orderId);
    }

    private void applyTrade(TradeExecutedEvent trade) {
        BigDecimal quoteQuantity = quoteQuantity(trade);
        BigDecimal exactNotional = trade.price().multiply(trade.quantity());
        TradeParticipant buyer = trade.buyer();
        TradeParticipant seller = trade.seller();
        OffsetDateTime executedAt = trade.timestamp().atOffset(ZoneOffset.UTC);

        int inserted =
                jdbc.update(
                        """
                INSERT INTO trades (id, trade_sequence, symbol, buyer_order_id, seller_order_id,
                    buyer_user_id, seller_user_id, price, quantity, quote_quantity,
                    buyer_fee, buyer_fee_asset, seller_fee, seller_fee_asset, maker_side, executed_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (id) DO NOTHING
                """,
                        trade.tradeId(),
                        trade.tradeSequence(),
                        trade.symbol().value(),
                        buyer.orderId(),
                        seller.orderId(),
                        buyer.userId(),
                        seller.userId(),
                        trade.price(),
                        trade.quantity(),
                        quoteQuantity,
                        buyer.fee(),
                        buyer.feeAsset().code(),
                        seller.fee(),
                        seller.feeAsset().code(),
                        trade.maker().side().name(),
                        executedAt);
        if (inserted == 0) {
            return;
        }

        applyFill(
                buyer, trade.symbol(), trade.quantity(), quoteQuantity, exactNotional, executedAt);
        applyFill(
                seller, trade.symbol(), trade.quantity(), quoteQuantity, exactNotional, executedAt);
    }

    private static BigDecimal quoteQuantity(TradeExecutedEvent trade) {
        try {
            return FixedPoint.toBigDecimal(
                    FixedPoint.multiply(
                            FixedPoint.fromBigDecimal(trade.price()),
                            FixedPoint.fromBigDecimal(trade.quantity())));
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException(
                    "Trade outside fixed-point range: " + trade.tradeId(), ex);
        }
    }

    private void applyFill(
            TradeParticipant participant,
            Symbol symbol,
            BigDecimal quantity,
            BigDecimal quoteQuantity,
            BigDecimal exactNotional,
            OffsetDateTime executedAt) {
        BigDecimal priorFilledQuantity = participant.cumulativeFilledQuantity().subtract(quantity);
        // Order lifecycle records can arrive before their fills because Kafka orders each topic
        // separately.
        int updated =
                jdbc.update(
                        """
                UPDATE orders
                SET status = """
                                + PRESERVE_TERMINAL_STATUS
                                + """
                    ,
                    filled_quantity = filled_quantity + ?,
                    filled_quote_quantity = filled_quote_quantity + ?,
                    avg_price = ROUND((filled_price_notional + ?) / (filled_quantity + ?), 8),
                    filled_price_notional = filled_price_notional + ?,
                    total_fee = total_fee + ?,
                    fee_asset = ?,
                    updated_at = GREATEST(updated_at, ?)
                WHERE id = ? AND user_id = ? AND symbol = ? AND side = ?
                  AND filled_quantity = ?
                """,
                        participant.status().name(),
                        quantity,
                        quoteQuantity,
                        exactNotional,
                        quantity,
                        exactNotional,
                        participant.fee(),
                        participant.feeAsset().code(),
                        executedAt,
                        participant.orderId(),
                        participant.userId(),
                        symbol.value(),
                        participant.side().name(),
                        priorFilledQuantity);
        if (updated != 1) {
            throw new DataIntegrityViolationException(
                    "Missing or mismatched order or preceding fills for "
                            + participant.orderId()
                            + " (expected filled quantity "
                            + priorFilledQuantity
                            + ")");
        }
    }

    private static void requireOrder(int updated, UUID orderId) {
        if (updated != 1) {
            throw new DataIntegrityViolationException(
                    "Missing or mismatched order for trading event: " + orderId);
        }
    }
}
