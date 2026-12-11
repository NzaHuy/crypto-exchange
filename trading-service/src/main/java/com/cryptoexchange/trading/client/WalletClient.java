package com.cryptoexchange.trading.client;

import com.cryptoexchange.common.dto.ReleaseBalanceRequest;
import com.cryptoexchange.common.dto.ReserveBalanceRequest;
import com.cryptoexchange.common.dto.ReserveBalanceResponse;

/**
 * Client boundary for synchronous pre-trade balance reservations and releases in Wallet Service.
 */
public interface WalletClient {

    /**
     * Synchronously reserves available funds in Wallet Service for an incoming order.
     *
     * @param request validated balance reservation payload
     * @return reservation summary from Wallet Service
     */
    ReserveBalanceResponse reserve(ReserveBalanceRequest request);

    /**
     * Synchronously releases previously reserved funds in Wallet Service (used as a compensating
     * rollback if order persistence fails after a successful reservation).
     *
     * @param request validated balance release payload
     */
    void release(ReleaseBalanceRequest request);
}
