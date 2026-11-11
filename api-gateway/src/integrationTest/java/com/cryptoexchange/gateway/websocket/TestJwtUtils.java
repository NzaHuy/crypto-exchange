package com.cryptoexchange.gateway.websocket;

import io.jsonwebtoken.Jwts;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;

/**
 * Shared test utility for formatting cryptographic keys and generating test tokens during
 * integration tests.
 */
public final class TestJwtUtils {

    private TestJwtUtils() {
        // Prevent instantiation of utility class
    }

    public static String toPem(PublicKey key) {
        return "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(key.getEncoded())
                + "\n-----END PUBLIC KEY-----";
    }

    public static String createToken(
            PrivateKey privateKey, String sub, String role, String issuer, Instant expiresAt) {
        return Jwts.builder()
                .issuer(issuer)
                .subject(sub)
                .claim("role", role)
                .claim("type", "ACCESS")
                .id(UUID.randomUUID().toString())
                .issuedAt(Date.from(Instant.now()))
                .expiration(Date.from(expiresAt))
                .signWith(privateKey, Jwts.SIG.RS256)
                .compact();
    }
}
