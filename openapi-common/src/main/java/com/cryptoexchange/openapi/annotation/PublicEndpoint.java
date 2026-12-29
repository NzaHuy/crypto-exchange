package com.cryptoexchange.openapi.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Explicitly marks a controller class or handler method as publicly accessible without a Bearer
 * Access Token, overriding the fail-closed global {@code BearerAuth} security requirement on mixed
 * services and suppressing automatic {@code 401 Unauthorized} response attachment.
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface PublicEndpoint {}
