package com.cryptoexchange.openapi.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares a non-default or multi-status {@code 2xx} HTTP success response (for example {@code 201
 * Created} alongside {@code 200 OK} on idempotent endpoints returning {@code
 * ResponseEntity<ApiResponse<T>>}). Companion to {@link ApiError} that avoids colliding with {@code
 * com.cryptoexchange.common.response.ApiResponse}.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Repeatable(ApiSuccesses.class)
public @interface ApiSuccess {

    int status();

    String description() default "";
}
