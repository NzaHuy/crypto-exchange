package com.cryptoexchange.openapi.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares API Gateway rate-limiting metadata for a controller class or handler method. Method
 * declarations override class-level defaults, including opting out via {@code enabled = false} or
 * documenting fail-closed {@code 503 Service Unavailable} behavior via {@code failClosed = true}.
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface RateLimited {

    boolean enabled() default true;

    boolean failClosed() default false;
}
