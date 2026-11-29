package com.cryptoexchange.auth.util;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * Utility for constructing RFC 6238 compliant {@code otpauth://} key URIs for authenticator app QR
 * code provisioning.
 */
public final class TotpKeyUriBuilder {

    public static final String DEFAULT_ALGORITHM = "SHA1";
    public static final int DEFAULT_DIGITS = 6;
    public static final int DEFAULT_PERIOD_SECONDS = 30;

    private TotpKeyUriBuilder() {}

    /**
     * Builds standard {@code otpauth://totp/{issuer}:{email}?secret={secret}&...} key URI.
     *
     * @param issuer service or organization name (e.g., "CryptoExchange")
     * @param accountEmail user's email address
     * @param secret unpadded Base32 shared TOTP secret
     * @return RFC 6238 key URI string
     * @throws NullPointerException if any parameter is null
     */
    public static String build(String issuer, String accountEmail, String secret) {
        Objects.requireNonNull(issuer, "issuer must not be null");
        Objects.requireNonNull(accountEmail, "accountEmail must not be null");
        Objects.requireNonNull(secret, "secret must not be null");

        String encodedIssuer =
                URLEncoder.encode(issuer.trim(), StandardCharsets.UTF_8).replace("+", "%20");
        String encodedEmail =
                URLEncoder.encode(accountEmail.trim(), StandardCharsets.UTF_8).replace("+", "%20");
        String cleanSecret = secret.trim();

        return String.format(
                "otpauth://totp/%s:%s?secret=%s&issuer=%s&algorithm=%s&digits=%d&period=%d",
                encodedIssuer,
                encodedEmail,
                cleanSecret,
                encodedIssuer,
                DEFAULT_ALGORITHM,
                DEFAULT_DIGITS,
                DEFAULT_PERIOD_SECONDS);
    }
}
