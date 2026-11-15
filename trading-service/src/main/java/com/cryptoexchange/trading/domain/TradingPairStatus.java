package com.cryptoexchange.trading.domain;

/** Status of a trading pair determining whether orders can be actively placed and matched. */
public enum TradingPairStatus {
    TRADING,
    HALTED
}
