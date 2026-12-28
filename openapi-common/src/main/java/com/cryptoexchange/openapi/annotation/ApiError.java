package com.cryptoexchange.openapi.annotation;

import com.cryptoexchange.common.enums.ErrorCode;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares a domain-specific HTTP error response returning {@code ApiErrorResponse}. Repeatable on
 * controller classes and handler methods to avoid colliding with {@code
 * com.cryptoexchange.common.response.ApiResponse}. Multiple declarations sharing an HTTP status are
 * merged into a single OpenAPI response listing all applicable {@link ErrorCode} values.
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Repeatable(ApiErrors.class)
public @interface ApiError {

    int status();

    String description() default "";

    ErrorCode[] codes() default {};
}
