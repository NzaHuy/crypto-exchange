package com.cryptoexchange.gateway.websocket.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuration properties for validating RS256 JWT tokens at the API Gateway.
 *
 * @param publicKey optional X.509 PEM-formatted RSA public key
 * @param issuer expected token issuer claim string (default crypto-exchange)
 */
@ConfigurationProperties(prefix = "jwt")
public record GatewayJwtProperties(
        String publicKey, @DefaultValue("crypto-exchange") String issuer) {}
