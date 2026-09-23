package com.cryptoexchange.common.exception;

import com.cryptoexchange.common.enums.ErrorCode;

/**
 * Thrown when an authenticated user lacks requisite roles or permissions for an operation.
 *
 * <p>Translates to HTTP 403 Forbidden.
 */
public class ForbiddenException extends BusinessException {

    public ForbiddenException(String message) {
        super(ErrorCode.FORBIDDEN, message);
    }
}
