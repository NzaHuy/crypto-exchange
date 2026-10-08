package com.cryptoexchange.gateway.websocket.registry;

import java.util.List;
import java.util.Optional;
import reactor.core.publisher.Sinks;

/** Registry managing active WebSocket client sessions and their stream subscriptions. */
public interface WebSocketSubscriptionRegistry {

    Sinks.Many<String> createSessionSink();

    Sinks.Many<String> registerSession(String sessionId);

    void registerSession(String sessionId, Sinks.Many<String> sink);

    void unregisterSession(String sessionId);

    boolean subscribe(String sessionId, List<String> streams);

    void unsubscribe(String sessionId, List<String> streams);

    List<String> getSubscriptions(String sessionId);

    <T> void broadcast(String stream, T data);

    <T> void broadcastUser(String userId, String stream, T data);

    void authenticateSession(String sessionId, String userId);

    boolean isSessionAuthenticated(String sessionId);

    Optional<String> getSessionUserId(String sessionId);

    int getActiveSessionCount();

    boolean isSessionRegistered(String sessionId);

    boolean isValidStream(String stream);

    boolean isPrivateStream(String stream);
}
