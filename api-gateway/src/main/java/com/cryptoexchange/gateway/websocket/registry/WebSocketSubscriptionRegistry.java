package com.cryptoexchange.gateway.websocket.registry;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import reactor.core.publisher.Sinks;

/** Registry managing active WebSocket client sessions and their stream subscriptions. */
public interface WebSocketSubscriptionRegistry {

    Sinks.Many<String> createSessionSink();

    Sinks.Many<String> registerSession(String sessionId);

    void registerSession(String sessionId, Sinks.Many<String> sink);

    void unregisterSession(String sessionId);

    SubscriptionResult subscribe(String sessionId, List<String> streams);

    UnsubscribeResult unsubscribe(String sessionId, List<String> streams);

    List<String> getSubscriptions(String sessionId);

    boolean sendToSession(String sessionId, String message);

    <T> void broadcast(String stream, T data);

    boolean hasSubscribers(String stream);

    <T> void broadcastUser(String userId, String stream, T data);

    AuthSessionResult authenticateSession(String sessionId, String userId, Instant expiresAt);

    void deauthenticateSession(String sessionId);

    int expireStaleSessions();

    boolean isSessionAuthenticated(String sessionId);

    Optional<String> getSessionUserId(String sessionId);

    int getActiveSessionCount();

    boolean isSessionRegistered(String sessionId);
}
