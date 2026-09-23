package com.cryptoexchange.common.event;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.model.Symbol;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * Common specification interface for orders defining full order parameters.
 *
 * <p>Implemented by commands and domain events carrying order placement details.
 */
public interface OrderSpecification {

    /**
     * ID of the order.
     *
     * @return order UUID
     */
    UUID orderId();

    /**
     * ID of the user placing or owning the order.
     *
     * @return user UUID
     */
    UUID userId();

    /**
     * Trading pair symbol.
     *
     * @return symbol
     */
    Symbol symbol();

    /**
     * Order side (BUY or SELL).
     *
     * @return order side
     */
    OrderSide side();

    /**
     * Limit price; null for pure market orders.
     *
     * @return price
     */
    BigDecimal price();

    /**
     * Total order quantity.
     *
     * @return quantity
     */
    BigDecimal quantity();

    /**
     * Time-in-force execution policy.
     *
     * @return time-in-force
     */
    TimeInForce timeInForce();

    /**
     * Activation trigger price for conditional orders; null otherwise.
     *
     * @return stop price or null
     */
    BigDecimal stopPrice();
}
