package com.cryptoexchange.gateway.websocket.registry;

/** Outcome of authenticating or re-authenticating a WebSocket session in the registry. */
public enum AuthSessionResult {
    /** Session was authenticated (or renewed for the same user) with an active expiration time. */
    AUTHENTICATED,
    /** Attempted to authenticate an active session under a different user identity. */
    USER_MISMATCH,
    /** Session is not currently registered in the registry. */
    SESSION_NOT_FOUND,
    /** Provided expiration timestamp is null or already in the past. */
    EXPIRED
}
