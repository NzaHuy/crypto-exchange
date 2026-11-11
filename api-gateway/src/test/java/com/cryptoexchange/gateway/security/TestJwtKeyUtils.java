package com.cryptoexchange.gateway.security;

import java.security.PublicKey;
import java.util.Base64;

/** Shared test utility for formatting RSA public keys as PEM strings across unit tests. */
public final class TestJwtKeyUtils {

    private TestJwtKeyUtils() {
        // Prevent instantiation
    }

    public static String toPem(PublicKey key) {
        return "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(key.getEncoded())
                + "\n-----END PUBLIC KEY-----";
    }
}
