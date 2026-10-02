package com.cryptoexchange.auth.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Strongly typed configuration properties for JWT issuance, token lifetimes, and RSA key pairs.
 *
 * @param accessTokenExpirationSeconds access token TTL in seconds (default 900 / 15 minutes)
 * @param refreshTokenExpirationSeconds refresh token TTL in seconds (default 604800 / 7 days)
 * @param issuer token issuer claim string (default crypto-exchange)
 * @param privateKey optional PKCS#8 PEM-formatted RSA private key
 * @param publicKey optional X.509 PEM-formatted RSA public key
 */
@ConfigurationProperties(prefix = "jwt")
public record JwtProperties(
        @DefaultValue("900") long accessTokenExpirationSeconds,
        @DefaultValue("604800") long refreshTokenExpirationSeconds,
        @DefaultValue("crypto-exchange") String issuer,
        String privateKey,
        String publicKey) {}
