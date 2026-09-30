package com.cryptoexchange.auth.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Validates that a CharSequence does not exceed a maximum byte length when encoded in UTF-8. */
@Documented
@Constraint(validatedBy = Utf8ByteSizeValidator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
public @interface Utf8ByteSize {

    String message() default "Value must not exceed {max} bytes in UTF-8 encoding";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    int max() default 72;
}
