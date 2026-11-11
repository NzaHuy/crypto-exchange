package com.cryptoexchange.gateway.security.exception;

/** Thrown when an RS256 JWT access token has expired. */
public class ExpiredTokenException extends RuntimeException {

    public ExpiredTokenException(String message) {
        super(message);
    }

    public ExpiredTokenException(String message, Throwable cause) {
        super(message, cause);
    }
}
