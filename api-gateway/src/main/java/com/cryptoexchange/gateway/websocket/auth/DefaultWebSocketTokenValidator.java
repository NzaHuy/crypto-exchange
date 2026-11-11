package com.cryptoexchange.gateway.websocket.auth;

import com.cryptoexchange.gateway.security.GatewayJwtClaims;
import com.cryptoexchange.gateway.security.GatewayJwtValidator;
import com.cryptoexchange.gateway.security.exception.ExpiredTokenException;
import com.cryptoexchange.gateway.security.exception.InvalidTokenException;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Validates WebSocket AUTH tokens by delegating RS256 cryptographic verification to {@link
 * GatewayJwtValidator}.
 */
@Component
public final class DefaultWebSocketTokenValidator implements WebSocketTokenValidator {

    private static final Logger log = LoggerFactory.getLogger(DefaultWebSocketTokenValidator.class);

    private final GatewayJwtValidator jwtValidator;

    public DefaultWebSocketTokenValidator(GatewayJwtValidator jwtValidator) {
        this.jwtValidator = jwtValidator;
    }

    @Override
    public Optional<String> validateAndExtractUserId(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }

        try {
            GatewayJwtClaims claims = jwtValidator.parseAndValidateAccessToken(token);
            return Optional.of(claims.userId().toString());
        } catch (ExpiredTokenException | InvalidTokenException e) {
            log.debug("Failed to verify RS256 JWT token on WebSocket: {}", e.getMessage());
            return Optional.empty();
        }
    }
}
