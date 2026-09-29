package com.cryptoexchange.auth.service;

import com.cryptoexchange.auth.dto.RegisterRequest;
import com.cryptoexchange.auth.dto.UserResponse;

/** Service contract for authentication and identity registration flows. */
public interface AuthService {

    /**
     * Registers a new user account with validated credentials and BCrypt password hashing.
     *
     * @param request registration credentials
     * @return created user profile
     */
    UserResponse register(RegisterRequest request);
}
