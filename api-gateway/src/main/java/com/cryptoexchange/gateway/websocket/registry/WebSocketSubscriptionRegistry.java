package com.cryptoexchange.gateway.websocket.registry;

import java.util.List;
import reactor.core.publisher.Sinks;

/** Registry managing active WebSocket client sessions and their stream subscriptions. */
public interface WebSocketSubscriptionRegistry {

    int DEFAULT_MAX_SUBSCRIPTIONS = 50;
    int MAX_SUBSCRIPTIONS_PER_CONNECTION = DEFAULT_MAX_SUBSCRIPTIONS;

    void registerSession(String sessionId, Sinks.Many<String> sink);

    void unregisterSession(String sessionId);

    boolean subscribe(String sessionId, List<String> streams);

    void unsubscribe(String sessionId, List<String> streams);

    List<String> getSubscriptions(String sessionId);

    <T> void broadcast(String stream, T data);

    <T> void broadcastUser(String userId, String stream, T data);

    void authenticateSession(String sessionId, String userId);

    boolean isSessionAuthenticated(String sessionId);

    java.util.Optional<String> getSessionUserId(String sessionId);

    int getActiveSessionCount();

    boolean isSessionRegistered(String sessionId);
}
