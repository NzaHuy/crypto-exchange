package com.cryptoexchange.wallet.domain;

import java.math.BigDecimal;

/** Tracks settled fills, reservation debits from trades, and the final quantity if known. */
public record OrderSettlement(
        BigDecimal filledQuantity,
        BigDecimal holdDebited,
        BigDecimal terminalQuantity,
        boolean legacyTerminationPending) {

    public OrderSettlement(
            BigDecimal filledQuantity, BigDecimal holdDebited, BigDecimal terminalQuantity) {
        this(filledQuantity, holdDebited, terminalQuantity, false);
    }

    public static final OrderSettlement EMPTY =
            new OrderSettlement(BigDecimal.ZERO, BigDecimal.ZERO, null);

    /** Remaining hold after trade debits and order-level releases. */
    public BigDecimal remainingHold(BigDecimal reserved, BigDecimal released) {
        return reserved.subtract(holdDebited).subtract(released);
    }

    /** Whether a terminal order still has fills arriving on the trades topic. */
    public boolean hasPendingFills() {
        return terminalQuantity != null && filledQuantity.compareTo(terminalQuantity) < 0;
    }
}
