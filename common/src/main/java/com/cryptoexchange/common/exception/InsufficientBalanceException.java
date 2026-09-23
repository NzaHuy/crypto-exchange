package com.cryptoexchange.common.exception;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.model.Asset;
import java.math.BigDecimal;

/**
 * Thrown when an order placement, withdrawal, or balance reservation exceeds available balance.
 *
 * <p>Translates to HTTP 400 Bad Request with code INSUFFICIENT_BALANCE.
 */
public class InsufficientBalanceException extends BusinessException {

    public InsufficientBalanceException(String message) {
        super(ErrorCode.INSUFFICIENT_BALANCE, message);
    }

    public InsufficientBalanceException(Asset asset, BigDecimal required, BigDecimal available) {
        this(asset == null ? null : asset.code(), required, available);
    }

    public InsufficientBalanceException(String asset, BigDecimal required, BigDecimal available) {
        super(
                ErrorCode.INSUFFICIENT_BALANCE,
                "Insufficient %s balance: required %s, available %s"
                        .formatted(asset, required, available));
    }
}
