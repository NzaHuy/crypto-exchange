package com.cryptoexchange.wallet.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;

/**
 * Incoming request payload for initiating an account withdrawal.
 *
 * @param asset canonical asset identifier (e.g. USDT, BTC)
 * @param amount positive withdrawal quantity with up to 8 decimal places
 */
public record WithdrawRequest(
        @NotBlank(message = "Asset must not be blank") String asset,
        @NotNull(message = "Amount must not be null")
                @Positive(message = "Amount must be strictly positive")
                @JsonFormat(shape = JsonFormat.Shape.STRING)
                BigDecimal amount) {}
