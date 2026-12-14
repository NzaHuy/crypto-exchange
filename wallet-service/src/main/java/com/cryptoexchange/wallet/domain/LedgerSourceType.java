package com.cryptoexchange.wallet.domain;

/** Business domain entity type originating a ledger journal entry. */
public enum LedgerSourceType {
    TRANSACTION,
    ORDER,
    ORDER_SETTLEMENT,
    TRADE
}
