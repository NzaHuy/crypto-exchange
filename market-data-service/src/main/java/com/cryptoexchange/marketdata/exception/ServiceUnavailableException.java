package com.cryptoexchange.marketdata.exception;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.BusinessException;

/**
 * Thrown when market data is temporarily unavailable (e.g. cold start cache warming).
 *
 * <p>Translates to HTTP 503 Service Unavailable via {@link MarketDataExceptionHandler}.
 */
public class ServiceUnavailableException extends BusinessException {

    public ServiceUnavailableException(String message) {
        super(ErrorCode.SERVICE_UNAVAILABLE, message);
    }

    public ServiceUnavailableException(ErrorCode errorCode, String message) {
        super(errorCode, message);
    }
}
