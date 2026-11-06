package com.cryptoexchange.auth.dto;

import com.cryptoexchange.auth.domain.User;
import com.cryptoexchange.auth.domain.UserRole;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.UUID;

/**
 * Public response DTO exposing authenticated user profile and security state.
 *
 * @param id user unique identifier (UUID v7)
 * @param email registered email address
 * @param username chosen display handle
 * @param nickname mutable display name, serialized explicitly even if null
 * @param role assigned authorization role
 * @param emailVerified email confirmation status
 * @param twoFactorEnabled whether 2FA is active
 * @param createdAt account creation timestamp
 */
public record UserProfileResponse(
        UUID id,
        String email,
        String username,
        @JsonInclude(JsonInclude.Include.ALWAYS) String nickname,
        UserRole role,
        boolean emailVerified,
        boolean twoFactorEnabled,
        Instant createdAt) {

    /**
     * Maps a User entity and its 2FA enablement status into a UserProfileResponse.
     *
     * @param user source user entity
     * @param twoFactorEnabled evaluated two-factor authentication status
     * @return populated UserProfileResponse
     */
    public static UserProfileResponse of(User user, boolean twoFactorEnabled) {
        return new UserProfileResponse(
                user.getId(),
                user.getEmail(),
                user.getUsername(),
                user.getNickname(),
                user.getRole(),
                user.isEmailVerified(),
                twoFactorEnabled,
                user.getCreatedAt());
    }
}
