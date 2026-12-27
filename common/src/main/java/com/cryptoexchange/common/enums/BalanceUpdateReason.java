package com.cryptoexchange.common.enums;

/** Business reason explaining why a user's wallet balance changed. */
public enum BalanceUpdateReason {
    TRADE_SETTLEMENT,
    ORDER_RESERVE,
    ORDER_RELEASE,
    ORDER_TERMINATION_RELEASE,
    DEPOSIT,
    WITHDRAWAL
}
