package com.cryptoexchange.common.exception;

import com.cryptoexchange.common.enums.ErrorCode;

/**
 * Base unchecked exception for all business and domain rule violations.
 *
 * <p>Carries a structured {@link ErrorCode} and HTTP status code for uniform exception translation
 * into {@link com.cryptoexchange.common.response.ApiErrorResponse}.
 */
public class BusinessException extends RuntimeException {

    private final ErrorCode errorCode;
    private final int httpStatus;

    public BusinessException(ErrorCode errorCode) {
        super(errorCode.getDefaultMessage());
        this.errorCode = errorCode;
        this.httpStatus = errorCode.getHttpStatus();
    }

    public BusinessException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
        this.httpStatus = errorCode.getHttpStatus();
    }

    public BusinessException(ErrorCode errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
        this.httpStatus = errorCode.getHttpStatus();
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }

    public int getHttpStatus() {
        return httpStatus;
    }
}
