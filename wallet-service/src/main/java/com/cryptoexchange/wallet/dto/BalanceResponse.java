package com.cryptoexchange.wallet.dto;

import com.cryptoexchange.wallet.domain.Balance;
import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Data transfer record representing a user's wallet balance for a specific asset.
 *
 * <p>Numeric balances are serialized as plain strings with fixed Satoshi precision (8 decimal
 * places) to prevent precision loss across clients and JSON parsers.
 *
 * @param asset asset currency code (e.g. BTC, USDT)
 * @param available available funds free to trade or withdraw
 * @param locked reserved funds held for open orders
 * @param total aggregate funds owned (available + locked)
 */
public record BalanceResponse(String asset, String available, String locked, String total) {

    private static final int PRECISION_SCALE = 8;
    private static final String DEFAULT_ZERO = "0.00000000";

    /**
     * Constructs a BalanceResponse from a domain Balance entity.
     *
     * @param balance domain balance entity
     * @return formatted BalanceResponse DTO
     */
    public static BalanceResponse from(Balance balance) {
        BigDecimal available = balance.available() != null ? balance.available() : BigDecimal.ZERO;
        BigDecimal locked = balance.locked() != null ? balance.locked() : BigDecimal.ZERO;
        BigDecimal total = available.add(locked);

        return new BalanceResponse(
                balance.asset(),
                formatAmount(available),
                formatAmount(locked),
                formatAmount(total));
    }

    private static String formatAmount(BigDecimal amount) {
        if (amount == null) {
            return DEFAULT_ZERO;
        }
        return amount.setScale(PRECISION_SCALE, RoundingMode.HALF_UP).toPlainString();
    }
}
