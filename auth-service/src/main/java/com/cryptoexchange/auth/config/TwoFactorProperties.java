package com.cryptoexchange.auth.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Strongly typed configuration properties for two-factor authentication (TOTP and AES encryption).
 *
 * @param aesKey optional Base64-encoded 256-bit AES secret key; when blank or null, an in-memory
 *     fallback key is generated
 * @param issuer token issuer name for TOTP QR code uri (default CryptoExchange)
 */
@ConfigurationProperties(prefix = "auth.2fa")
public record TwoFactorProperties(String aesKey, @DefaultValue("CryptoExchange") String issuer) {}
