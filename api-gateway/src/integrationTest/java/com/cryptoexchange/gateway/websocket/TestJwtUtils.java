package com.cryptoexchange.gateway.websocket;

import java.security.PublicKey;
import java.util.Base64;

/** Shared test utility for formatting cryptographic keys during integration tests. */
public final class TestJwtUtils {

    private TestJwtUtils() {
        // Prevent instantiation of utility class
    }

    public static String toPem(PublicKey key) {
        return "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(key.getEncoded())
                + "\n-----END PUBLIC KEY-----";
    }
}
