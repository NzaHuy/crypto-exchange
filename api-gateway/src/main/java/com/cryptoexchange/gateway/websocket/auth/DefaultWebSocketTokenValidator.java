package com.cryptoexchange.gateway.websocket.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Default implementation of WebSocketTokenValidator decoding JWT payloads and verifying expiration
 * and subject claim.
 */
@Component
public class DefaultWebSocketTokenValidator implements WebSocketTokenValidator {

    private static final Logger log = LoggerFactory.getLogger(DefaultWebSocketTokenValidator.class);
    private final ObjectMapper objectMapper;

    public DefaultWebSocketTokenValidator(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper.copy();
    }

    @Override
    public Optional<String> validateAndExtractUserId(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }

        String[] parts = token.trim().split("\\.");
        if (parts.length != 3) {
            log.debug("Token does not have 3 parts separated by dot");
            return Optional.empty();
        }

        try {
            byte[] decodedBytes = Base64.getUrlDecoder().decode(parts[1]);
            String payloadJson = new String(decodedBytes, StandardCharsets.UTF_8);
            JsonNode payload = objectMapper.readTree(payloadJson);

            if (!payload.has("sub") || payload.get("sub").asText().isBlank()) {
                log.debug("Token payload missing 'sub' claim");
                return Optional.empty();
            }

            if (payload.has("exp")) {
                long exp = payload.get("exp").asLong();
                if (exp > 0 && exp < Instant.now().getEpochSecond()) {
                    log.debug(
                            "Token is expired: exp={}, now={}",
                            exp,
                            Instant.now().getEpochSecond());
                    return Optional.empty();
                }
            }

            return Optional.of(payload.get("sub").asText());
        } catch (Exception e) {
            log.debug("Failed to decode token payload: {}", e.getMessage());
            return Optional.empty();
        }
    }
}
