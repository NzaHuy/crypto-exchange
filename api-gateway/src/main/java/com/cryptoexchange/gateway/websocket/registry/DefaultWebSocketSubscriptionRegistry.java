package com.cryptoexchange.gateway.websocket.registry;

import com.cryptoexchange.gateway.websocket.model.StreamDataMessage;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Sinks;

/**
 * Default in-memory implementation of WebSocketSubscriptionRegistry managing active sessions,
 * subscriptions, and outbound message delivery with backpressure.
 */
@Component
public class DefaultWebSocketSubscriptionRegistry implements WebSocketSubscriptionRegistry {

    private static final Logger log =
            LoggerFactory.getLogger(DefaultWebSocketSubscriptionRegistry.class);

    private final ObjectMapper objectMapper;
    private final ConcurrentMap<String, Set<String>> sessionToStreams = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Set<String>> streamToSessions = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Sinks.Many<String>> sessionSinks =
            new ConcurrentHashMap<>();

    public DefaultWebSocketSubscriptionRegistry(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper.copy();
    }

    @Override
    public void registerSession(String sessionId, Sinks.Many<String> sink) {
        sessionSinks.put(sessionId, sink);
        sessionToStreams.put(sessionId, ConcurrentHashMap.newKeySet());
        log.debug("Registered WebSocket session {}", sessionId);
    }

    @Override
    public void unregisterSession(String sessionId) {
        Set<String> subscribedStreams = sessionToStreams.remove(sessionId);
        if (subscribedStreams != null) {
            for (String stream : subscribedStreams) {
                removeSessionFromStream(stream, sessionId);
            }
        }
        sessionSinks.remove(sessionId);
        log.debug("Unregistered WebSocket session {}", sessionId);
    }

    @Override
    public boolean subscribe(String sessionId, List<String> streams) {
        Set<String> currentSubscriptions = sessionToStreams.get(sessionId);
        if (currentSubscriptions == null) {
            return false;
        }

        long newStreamsCount =
                streams.stream().filter(s -> !currentSubscriptions.contains(s)).count();
        if (currentSubscriptions.size() + newStreamsCount > MAX_SUBSCRIPTIONS_PER_CONNECTION) {
            log.warn(
                    "Session {} exceeded max subscriptions limit ({})",
                    sessionId,
                    MAX_SUBSCRIPTIONS_PER_CONNECTION);
            return false;
        }

        for (String stream : streams) {
            currentSubscriptions.add(stream);
            streamToSessions
                    .computeIfAbsent(stream, k -> ConcurrentHashMap.newKeySet())
                    .add(sessionId);
        }

        log.debug("Session {} subscribed to {} stream(s)", sessionId, streams.size());
        return true;
    }

    @Override
    public void unsubscribe(String sessionId, List<String> streams) {
        Set<String> currentSubscriptions = sessionToStreams.get(sessionId);
        if (currentSubscriptions == null) {
            return;
        }

        for (String stream : streams) {
            currentSubscriptions.remove(stream);
            removeSessionFromStream(stream, sessionId);
        }
        log.debug("Session {} unsubscribed from {} stream(s)", sessionId, streams.size());
    }

    private void removeSessionFromStream(String stream, String sessionId) {
        Set<String> sessions = streamToSessions.get(stream);
        if (sessions != null) {
            sessions.remove(sessionId);
            if (sessions.isEmpty()) {
                streamToSessions.remove(stream, Collections.emptySet());
            }
        }
    }

    @Override
    public List<String> getSubscriptions(String sessionId) {
        Set<String> streams = sessionToStreams.get(sessionId);
        if (streams == null) {
            return List.of();
        }
        List<String> sortedStreams = new ArrayList<>(streams);
        Collections.sort(sortedStreams);
        return Collections.unmodifiableList(sortedStreams);
    }

    @Override
    public void broadcast(String stream, Object data) {
        Set<String> sessionIds = streamToSessions.get(stream);
        if (sessionIds == null || sessionIds.isEmpty()) {
            return;
        }

        String payload;
        try {
            payload = objectMapper.writeValueAsString(new StreamDataMessage(stream, data));
        } catch (JsonProcessingException e) {
            log.error("Failed to serialize stream data for stream {}", stream, e);
            return;
        }

        for (String sessionId : sessionIds) {
            Sinks.Many<String> sink = sessionSinks.get(sessionId);
            if (sink != null) {
                Sinks.EmitResult result = sink.tryEmitNext(payload);
                if (result == Sinks.EmitResult.FAIL_OVERFLOW) {
                    log.warn("Slow consumer detected on session {}. Buffer overflowed.", sessionId);
                    sink.tryEmitError(new IllegalStateException("Slow consumer buffer overflow"));
                    unregisterSession(sessionId);
                } else if (result.isFailure() && result != Sinks.EmitResult.FAIL_TERMINATED) {
                    log.warn("Failed to emit message to session {}: {}", sessionId, result);
                }
            }
        }
    }

    @Override
    public void sendToSession(String sessionId, String textMessage) {
        Sinks.Many<String> sink = sessionSinks.get(sessionId);
        if (sink != null) {
            Sinks.EmitResult result = sink.tryEmitNext(textMessage);
            if (result.isFailure()) {
                log.warn("Failed to send message to session {}: {}", sessionId, result);
            }
        }
    }

    @Override
    public int getActiveSessionCount() {
        return sessionSinks.size();
    }

    @Override
    public boolean isSessionRegistered(String sessionId) {
        return sessionSinks.containsKey(sessionId);
    }
}
