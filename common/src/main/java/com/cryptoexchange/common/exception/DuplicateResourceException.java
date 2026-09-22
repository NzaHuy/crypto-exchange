package com.cryptoexchange.common.exception;

import com.cryptoexchange.common.enums.ErrorCode;

/**
 * Thrown when attempting to create a resource that violates uniqueness constraints (e.g. duplicate
 * user email or clientOrderId).
 *
 * <p>Translates to HTTP 409 Conflict.
 */
public class DuplicateResourceException extends BusinessException {

    public DuplicateResourceException(String message) {
        super(ErrorCode.USER_ALREADY_EXISTS, message);
    }

    public DuplicateResourceException(ErrorCode errorCode, String message) {
        super(errorCode, message);
    }
}
