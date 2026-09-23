package com.cryptoexchange.common.exception;

import com.cryptoexchange.common.enums.ErrorCode;

/**
 * Thrown when an unauthenticated request attempts access to protected resources.
 *
 * <p>Translates to HTTP 401 Unauthorized.
 */
public class UnauthorizedException extends BusinessException {

    public UnauthorizedException(String message) {
        super(ErrorCode.UNAUTHORIZED, message);
    }

    public UnauthorizedException(ErrorCode errorCode, String message) {
        super(errorCode, message);
    }
}
