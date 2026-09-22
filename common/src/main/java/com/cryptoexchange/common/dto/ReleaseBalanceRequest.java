package com.cryptoexchange.common.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * Request payload sent to Wallet Service to release previously reserved funds (e.g. order cancel).
 *
 * @param userId ID of the user whose balance is to be released
 * @param orderId ID of the order being cancelled or expired
 * @param asset asset currency to release from locked to available
 * @param amount quantity to release
 */
public record ReleaseBalanceRequest(
        @NotNull UUID userId,
        @NotNull UUID orderId,
        @NotBlank String asset,
        @NotNull @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount) {}
