package com.cryptoexchange.auth.validation;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.nio.charset.StandardCharsets;

/**
 * Constraint validator enforcing maximum UTF-8 byte length to protect against BCrypt truncation.
 */
public class Utf8ByteSizeValidator implements ConstraintValidator<Utf8ByteSize, CharSequence> {

    private int max;

    @Override
    public void initialize(Utf8ByteSize constraintAnnotation) {
        this.max = constraintAnnotation.max();
    }

    @Override
    public boolean isValid(CharSequence value, ConstraintValidatorContext context) {
        if (value == null) {
            return true;
        }
        return value.toString().getBytes(StandardCharsets.UTF_8).length <= max;
    }
}
