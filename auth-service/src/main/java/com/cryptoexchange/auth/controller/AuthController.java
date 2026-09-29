package com.cryptoexchange.auth.controller;

import com.cryptoexchange.auth.dto.RegisterRequest;
import com.cryptoexchange.auth.dto.RegisterResponse;
import com.cryptoexchange.auth.dto.UserResponse;
import com.cryptoexchange.auth.service.AuthService;
import com.cryptoexchange.common.response.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** REST controller exposing authentication endpoints including user registration. */
@RestController
@RequestMapping({"/api/v1/auth", ""})
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    /**
     * Registers a new user account with validated credentials.
     *
     * @param request registration input payload
     * @return 201 Created with {data: {user}} wrapped in ApiResponse envelope
     */
    @PostMapping("/register")
    public ResponseEntity<ApiResponse<RegisterResponse>> register(
            @Valid @RequestBody RegisterRequest request) {
        UserResponse response = authService.register(request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(new RegisterResponse(response)));
    }
}
