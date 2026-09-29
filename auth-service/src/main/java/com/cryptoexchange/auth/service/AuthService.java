package com.cryptoexchange.auth.service;

import com.cryptoexchange.auth.domain.User;
import com.cryptoexchange.auth.domain.UserRole;
import com.cryptoexchange.auth.dto.RegisterRequest;
import com.cryptoexchange.auth.dto.UserResponse;
import com.cryptoexchange.auth.repository.UserRepository;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.DuplicateResourceException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Service executing user registration, credential hashing, and identity operations. */
@Service
public class AuthService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public AuthService(UserRepository userRepository, PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    /**
     * Registers a new user account with validated credentials and BCrypt password hashing.
     *
     * @param request registration credentials
     * @return created user profile
     */
    @Transactional
    public UserResponse register(RegisterRequest request) {
        String email = request.email();
        String username = request.username();

        if (userRepository.existsByEmail(email)) {
            throw new DuplicateResourceException(
                    ErrorCode.USER_ALREADY_EXISTS, "User with this email already exists");
        }

        if (userRepository.existsByUsername(username)) {
            throw new DuplicateResourceException(
                    ErrorCode.USER_ALREADY_EXISTS, "User with this username already exists");
        }

        String passwordHash = passwordEncoder.encode(request.password());

        User user =
                User.builder()
                        .email(email)
                        .username(username)
                        .passwordHash(passwordHash)
                        .role(UserRole.ROLE_USER)
                        .emailVerified(false)
                        .enabled(true)
                        .build();

        User savedUser = userRepository.save(user);
        return UserResponse.fromEntity(savedUser);
    }
}
