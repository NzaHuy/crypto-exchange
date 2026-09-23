package com.cryptoexchange.common.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import jakarta.validation.constraints.NotNull;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Value object representing a cryptographic or fiat currency asset code (e.g. BTC, USDT).
 *
 * <p>Enforces uppercase alphanumeric representation with length between 2 and 10 characters.
 * Serializes as a plain JSON string literal via {@link JsonValue} and deserializes via {@link
 * JsonCreator}.
 *
 * @param code canonical uppercase asset code
 */
public record Asset(@NotNull @JsonValue String code) implements Comparable<Asset> {

    private static final Pattern PATTERN = Pattern.compile("^[A-Z0-9]{2,10}$");

    /**
     * Compact constructor validating asset code invariants.
     *
     * @throws NullPointerException if code is null
     * @throws IllegalArgumentException if code does not match required format
     */
    public Asset {
        Objects.requireNonNull(code, "Asset code must not be null");
        if (!PATTERN.matcher(code).matches()) {
            throw new IllegalArgumentException(
                    "Invalid asset code format '%s'. Must be 2-10 uppercase alphanumeric characters."
                            .formatted(code));
        }
    }

    /**
     * Factory method creating an {@link Asset} instance.
     *
     * @param code asset code string
     * @return constructed Asset instance, or null if input is null
     */
    @JsonCreator
    public static Asset of(String code) {
        return code == null ? null : new Asset(code);
    }

    @Override
    public int compareTo(Asset other) {
        return this.code.compareTo(other.code);
    }

    @Override
    public String toString() {
        return code;
    }
}
