package com.cryptoexchange.gateway.websocket;

import java.security.PublicKey;
import java.util.Base64;

/** Test utility methods for WebSocket tests. */
public final class WebSocketTestUtils {

    private WebSocketTestUtils() {}

    /** Converts an RSA PublicKey to PEM-encoded format for test configuration. */
    public static String toPem(PublicKey key) {
        return "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(key.getEncoded())
                + "\n-----END PUBLIC KEY-----";
    }
}
