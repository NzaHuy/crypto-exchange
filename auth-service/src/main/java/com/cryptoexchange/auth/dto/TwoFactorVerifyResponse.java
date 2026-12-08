package com.cryptoexchange.auth.dto;

import java.time.Instant;

/**
 * Response payload confirming successful two-factor authentication enrollment.
 *
 * @param enabled whether two-factor authentication is active for the account
 * @param verifiedAt UTC timestamp when initial TOTP verification succeeded
 */
public record TwoFactorVerifyResponse(boolean enabled, Instant verifiedAt) {}
