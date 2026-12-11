package com.cryptoexchange.trading.dto;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;

/**
 * Inbound REST payload for placing a new spot order via {@code POST /api/v1/trading/orders}.
 *
 * @param symbol trading pair symbol (normalized to canonical form, e.g. BTC_USDT)
 * @param side BUY or SELL
 * @param type LIMIT, STOP_LIMIT, or MARKET
 * @param quantity positive base-asset order quantity
 * @param price limit price (required for LIMIT and STOP_LIMIT)
 * @param stopPrice trigger price (required for STOP_LIMIT)
 * @param timeInForce optional execution policy (defaults to GTC for LIMIT and STOP_LIMIT)
 * @param clientOrderId optional user-scoped unique identifier (1-100 chars: [a-zA-Z0-9_-])
 */
public record PlaceOrderRequest(
        @NotBlank(message = "symbol must not be blank") String symbol,
        @NotNull(message = "side must not be null") OrderSide side,
        @NotNull(message = "type must not be null") OrderType type,
        @NotNull(message = "quantity must not be null")
                @Positive(message = "quantity must be strictly positive")
                BigDecimal quantity,
        @Positive(message = "price must be strictly positive") BigDecimal price,
        @Positive(message = "stopPrice must be strictly positive") BigDecimal stopPrice,
        TimeInForce timeInForce,
        @Pattern(
                        regexp = "^[a-zA-Z0-9_-]{1,100}$",
                        message =
                                "clientOrderId must be 1-100 alphanumeric, hyphen, or underscore"
                                        + " characters")
                String clientOrderId) {}
