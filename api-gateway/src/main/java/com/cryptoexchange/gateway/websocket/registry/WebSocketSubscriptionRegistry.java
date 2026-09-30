package com.cryptoexchange.gateway.websocket.registry;

import java.util.List;
import reactor.core.publisher.Sinks;

/** Registry managing active WebSocket client sessions and their stream subscriptions. */
public interface WebSocketSubscriptionRegistry {

    int MAX_SUBSCRIPTIONS_PER_CONNECTION = 50;

    void registerSession(String sessionId, Sinks.Many<String> sink);

    void unregisterSession(String sessionId);

    boolean subscribe(String sessionId, List<String> streams);

    void unsubscribe(String sessionId, List<String> streams);

    List<String> getSubscriptions(String sessionId);

    void broadcast(String stream, Object data);

    void sendToSession(String sessionId, String textMessage);

    int getActiveSessionCount();

    boolean isSessionRegistered(String sessionId);
}
