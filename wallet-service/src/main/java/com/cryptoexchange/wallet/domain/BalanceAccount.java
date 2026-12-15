package com.cryptoexchange.wallet.domain;

import java.util.UUID;

/** Identifies the balance account for one owner and asset. */
public record BalanceAccount(UUID userId, String asset) {}
