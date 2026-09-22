package com.cryptoexchange.common.response;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Details of an individual field or parameter validation failure.
 *
 * @param field name of the input field or parameter that caused the violation
 * @param message description of the validation failure rule
 * @param rejectedValue value submitted that failed validation
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ValidationError(String field, String message, Object rejectedValue) {}
