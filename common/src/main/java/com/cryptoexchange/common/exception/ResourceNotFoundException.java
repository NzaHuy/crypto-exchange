package com.cryptoexchange.common.exception;

import com.cryptoexchange.common.enums.ErrorCode;

/**
 * Thrown when an entity, record, or resource requested by ID cannot be found.
 *
 * <p>Translates to HTTP 404 Not Found.
 */
public class ResourceNotFoundException extends BusinessException {

    public ResourceNotFoundException(String message) {
        super(ErrorCode.RESOURCE_NOT_FOUND, message);
    }

    public ResourceNotFoundException(String resourceName, Object id) {
        super(ErrorCode.RESOURCE_NOT_FOUND, "%s not found with id: %s".formatted(resourceName, id));
    }

    public ResourceNotFoundException(ErrorCode errorCode, String message) {
        super(errorCode, message);
    }

    public ResourceNotFoundException(ErrorCode errorCode, String resourceName, Object id) {
        super(errorCode, "%s not found with id: %s".formatted(resourceName, id));
    }
}
