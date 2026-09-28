package com.cryptoexchange.marketdata.domain.reference;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.model.Symbol;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

/** Immutable domain representation of a trade executed on an external reference exchange. */
public record ReferenceTrade(
        Symbol symbol,
        BigDecimal price,
        BigDecimal quantity,
        Instant timestamp,
        OrderSide takerSide,
        String externalTradeId) {

    public ReferenceTrade {
        Objects.requireNonNull(symbol, "symbol must not be null");
        Objects.requireNonNull(price, "price must not be null");
        Objects.requireNonNull(quantity, "quantity must not be null");
        Objects.requireNonNull(timestamp, "timestamp must not be null");
        Objects.requireNonNull(takerSide, "takerSide must not be null");
    }
}
