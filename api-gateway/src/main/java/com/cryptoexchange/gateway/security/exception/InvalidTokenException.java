package com.cryptoexchange.gateway.security.exception;

/**
 * Thrown when an RS256 JWT access token has an invalid signature, malformed structure, or violates
 * security invariants.
 */
public class InvalidTokenException extends RuntimeException {

    public InvalidTokenException(String message) {
        super(message);
    }

    public InvalidTokenException(String message, Throwable cause) {
        super(message, cause);
    }
}
