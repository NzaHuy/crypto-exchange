package com.cryptoexchange.trading.client;

import com.cryptoexchange.common.dto.ReserveBalanceRequest;
import com.cryptoexchange.common.dto.ReserveBalanceResponse;

/** Client boundary for synchronous pre-trade balance reservations in Wallet Service. */
public interface WalletClient {

    /**
     * Synchronously reserves available funds in Wallet Service for an incoming order.
     *
     * @param request validated balance reservation payload
     * @return reservation summary from Wallet Service
     */
    ReserveBalanceResponse reserve(ReserveBalanceRequest request);
}
