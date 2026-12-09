package com.cryptoexchange.auth.dto;

/**
 * Intermediate authentication response returned when a user with active 2FA passes primary
 * credential verification.
 *
 * @param requires2FA always {@code true}, indicating second-factor verification is required
 * @param tempToken short-lived RS256 JWT ({@code type: TEMP_2FA}, 5-minute TTL)
 */
public record TwoFactorChallengeResponse(boolean requires2FA, String tempToken)
        implements LoginResult {}
