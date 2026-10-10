package com.cryptoexchange.common.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.NotNull;
import java.util.Objects;

/**
 * Details of an individual field or parameter validation failure.
 *
 * @param field name of the input field or parameter that caused the violation
 * @param message description of the validation failure rule
 * @param rejectedValue value submitted that failed validation
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ValidationError(
        @NotNull String field, @NotNull String message, Object rejectedValue) {

    /** Compact constructor enforcing non-null field and message. */
    public ValidationError {
        Objects.requireNonNull(field, "field must not be null");
        Objects.requireNonNull(message, "message must not be null");
    }
}
