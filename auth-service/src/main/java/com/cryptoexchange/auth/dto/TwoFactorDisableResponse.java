package com.cryptoexchange.auth.dto;

/**
 * Response payload confirming successful two-factor authentication deactivation.
 *
 * @param enabled whether two-factor authentication is active for the account (always false)
 */
public record TwoFactorDisableResponse(boolean enabled) {}
