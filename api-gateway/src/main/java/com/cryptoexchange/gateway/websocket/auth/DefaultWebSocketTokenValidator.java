package com.cryptoexchange.gateway.websocket.auth;

import com.cryptoexchange.gateway.security.GatewayJwtClaims;
import com.cryptoexchange.gateway.security.GatewayJwtValidator;
import com.cryptoexchange.gateway.security.exception.ExpiredTokenException;
import com.cryptoexchange.gateway.security.exception.InvalidTokenException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Validates WebSocket AUTH tokens by delegating RS256 cryptographic verification to {@link
 * GatewayJwtValidator}, distinguishing expired tokens from invalid or forged tokens.
 */
@Component
public final class DefaultWebSocketTokenValidator implements WebSocketTokenValidator {

    private static final Logger log = LoggerFactory.getLogger(DefaultWebSocketTokenValidator.class);

    private final GatewayJwtValidator jwtValidator;

    public DefaultWebSocketTokenValidator(GatewayJwtValidator jwtValidator) {
        this.jwtValidator = jwtValidator;
    }

    @Override
    public WebSocketAuthValidationResult validate(String token) {
        if (token == null || token.isBlank()) {
            return new WebSocketAuthValidationResult.Invalid();
        }

        try {
            GatewayJwtClaims claims = jwtValidator.parseAndValidateAccessToken(token);
            return new WebSocketAuthValidationResult.Valid(claims.userId(), claims.expiresAt());
        } catch (ExpiredTokenException e) {
            log.debug("WebSocket JWT access token has expired: {}", e.getMessage());
            return new WebSocketAuthValidationResult.Expired();
        } catch (InvalidTokenException e) {
            log.debug("Failed to verify RS256 JWT token on WebSocket: {}", e.getMessage());
            return new WebSocketAuthValidationResult.Invalid();
        }
    }
}
