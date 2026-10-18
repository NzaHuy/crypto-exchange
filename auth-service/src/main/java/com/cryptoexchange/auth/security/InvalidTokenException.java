package com.cryptoexchange.auth.security;

import org.springframework.security.core.AuthenticationException;

/**
 * Thrown when an access token has an invalid signature, malformed structure, or violated
 * invariants.
 */
public class InvalidTokenException extends AuthenticationException {

    public InvalidTokenException(String msg) {
        super(msg);
    }

    public InvalidTokenException(String msg, Throwable cause) {
        super(msg, cause);
    }
}
