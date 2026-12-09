package com.cryptoexchange.auth.dto;

/**
 * Authentication response payload containing the issued token pair and validity duration.
 *
 * @param accessToken RS256 digitally signed JWT access token
 * @param refreshToken high-entropy opaque refresh token string
 * @param expiresIn access token validity duration in seconds (RFC 6749)
 */
public record LoginResponse(String accessToken, String refreshToken, long expiresIn)
        implements LoginResult {}
