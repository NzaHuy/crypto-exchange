package com.cryptoexchange.auth.dto;

/**
 * Sealed outcome of primary credential authentication, representing either an issued session token
 * pair or an intermediate two-factor authentication challenge.
 */
public sealed interface LoginResult permits LoginResponse, TwoFactorChallengeResponse {}
