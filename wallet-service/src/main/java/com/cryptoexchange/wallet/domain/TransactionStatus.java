package com.cryptoexchange.wallet.domain;

/** Lifecycle status of a wallet transaction. */
public enum TransactionStatus {
    PENDING,
    COMPLETED,
    FAILED,
    CANCELLED
}
