package com.cryptoexchange.auth.dto;

/**
 * Top-level response data wrapper providing { "user": { ... } } structure inside ApiResponse.
 *
 * @param user registered user profile payload
 */
public record RegisterResponse(UserResponse user) {}
