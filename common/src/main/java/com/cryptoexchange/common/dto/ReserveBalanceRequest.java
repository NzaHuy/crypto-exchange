package com.cryptoexchange.common.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * Request payload sent from Trading Service to Wallet Service to lock funds prior to order entry.
 *
 * @param userId ID of the user whose balance is to be reserved
 * @param orderId unique ID of the order initiating the reservation
 * @param asset asset currency to reserve (e.g. "USDT", "BTC")
 * @param amount quantity to reserve from available balance into locked balance
 */
public record ReserveBalanceRequest(
        @NotNull UUID userId,
        @NotNull UUID orderId,
        @NotBlank String asset,
        @NotNull @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount) {}
