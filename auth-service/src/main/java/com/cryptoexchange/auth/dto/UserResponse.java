package com.cryptoexchange.auth.dto;

import com.cryptoexchange.auth.domain.User;
import java.time.Instant;
import java.util.UUID;

/**
 * Public response DTO exposing non-sensitive user identity details.
 *
 * @param id user unique identifier (UUID v7)
 * @param email registered email address
 * @param username chosen handle
 * @param role assigned authorization role
 * @param emailVerified verification status
 * @param createdAt registration timestamp
 */
public record UserResponse(
        UUID id,
        String email,
        String username,
        String role,
        boolean emailVerified,
        Instant createdAt) {

    /**
     * Maps a User entity into a sanitized UserResponse.
     *
     * @param user source entity
     * @return public user profile DTO
     */
    public static UserResponse fromEntity(User user) {
        return new UserResponse(
                user.getId(),
                user.getEmail(),
                user.getUsername(),
                user.getRole().name(),
                user.isEmailVerified(),
                user.getCreatedAt());
    }
}
