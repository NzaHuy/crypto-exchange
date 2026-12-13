package com.cryptoexchange.trading.service;

import com.cryptoexchange.common.model.Symbol;

/** Port for retrieving fresh external reference prices for order price protection. */
public interface ReferencePriceProvider {

    /**
     * Retrieves a fresh reference price snapshot for the given trading pair symbol.
     *
     * @param symbol canonical trading pair symbol (e.g. {@code BTC_USDT})
     * @return fresh reference price snapshot
     */
    ReferencePriceSnapshot getReferencePrice(Symbol symbol);
}
