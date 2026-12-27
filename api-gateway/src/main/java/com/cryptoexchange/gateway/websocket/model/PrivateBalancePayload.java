package com.cryptoexchange.gateway.websocket.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * Authoritative readable camelCase wire payload pushed to authenticated clients on {@code
 * account@balance} after wallet database commits.
 *
 * <p>Omits {@code userId} because the WebSocket session is already bound to a single authenticated
 * user.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PrivateBalancePayload(
        String eventType,
        String eventId,
        String reason,
        String referenceId,
        List<AssetBalance> balances,
        long timestamp) {

    public PrivateBalancePayload {
        balances = balances != null ? List.copyOf(balances) : List.of();
    }

    /**
     * Wire representation of a single asset's committed balance snapshot.
     *
     * @param asset normalized asset code (e.g. BTC, USDT)
     * @param available free balance as plain decimal string
     * @param locked reserved balance as plain decimal string
     * @param total sum of available and locked balances as plain decimal string
     */
    public record AssetBalance(String asset, String available, String locked, String total) {}
}
