package com.cryptoexchange.auth.security;

import org.springframework.security.core.AuthenticationException;

/** Thrown when an incoming access token has expired past its expiration timestamp. */
public class ExpiredTokenException extends AuthenticationException {

    public ExpiredTokenException(String msg) {
        super(msg);
    }

    public ExpiredTokenException(String msg, Throwable cause) {
        super(msg, cause);
    }
}
