package com.cryptoexchange.gateway.websocket.registry;

import com.cryptoexchange.gateway.websocket.config.GatewayWebSocketProperties;
import com.cryptoexchange.gateway.websocket.model.StreamDataMessage;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Sinks;

/**
 * Default in-memory implementation of WebSocketSubscriptionRegistry managing active sessions,
 * subscriptions, user authentication states, and outbound message delivery with backpressure.
 */
@Component
public class DefaultWebSocketSubscriptionRegistry implements WebSocketSubscriptionRegistry {

    private static final Logger log =
            LoggerFactory.getLogger(DefaultWebSocketSubscriptionRegistry.class);

    private static final Pattern PUBLIC_STREAM_PATTERN =
            Pattern.compile(
                    "^[a-z0-9_-]+@(trade|ticker|depth([0-9]+)?(@[0-9]+ms)?|kline_[a-z0-9_]+)$");
    private static final Pattern PRIVATE_STREAM_PATTERN =
            Pattern.compile("^account@(order|balance)$");

    private final ObjectMapper objectMapper;
    private final GatewayWebSocketProperties properties;
    private final ConcurrentMap<String, Set<String>> sessionToStreams = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Set<String>> streamToSessions = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Sinks.Many<String>> sessionSinks =
            new ConcurrentHashMap<>();
    private final ConcurrentMap<String, String> sessionToUser = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Set<String>> userToSessions = new ConcurrentHashMap<>();

    public DefaultWebSocketSubscriptionRegistry(
            ObjectMapper objectMapper, GatewayWebSocketProperties properties) {
        this.objectMapper = objectMapper.copy();
        this.properties = properties != null ? properties : new GatewayWebSocketProperties(50, 512);
    }

    @Override
    public void registerSession(String sessionId, Sinks.Many<String> sink) {
        if (sessionSinks.containsKey(sessionId)) {
            unregisterSession(sessionId);
        }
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
        String userId = sessionToUser.remove(sessionId);
        if (userId != null) {
            Set<String> sessions = userToSessions.get(userId);
            if (sessions != null) {
                sessions.remove(sessionId);
                if (sessions.isEmpty()) {
                    userToSessions.remove(userId, Collections.emptySet());
                }
            }
        }
        sessionSinks.remove(sessionId);
        log.debug("Unregistered WebSocket session {}", sessionId);
    }

    @Override
    public boolean subscribe(String sessionId, List<String> streams) {
        Set<String> currentSubscriptions = sessionToStreams.get(sessionId);
        if (currentSubscriptions == null || streams == null || streams.isEmpty()) {
            return false;
        }

        List<String> normalizedStreams = new ArrayList<>(streams.size());
        for (String stream : streams) {
            if (!isValidStream(stream)) {
                log.warn(
                        "Session {} attempted to subscribe to invalid stream '{}'",
                        sessionId,
                        stream);
                return false;
            }
            if (isPrivateStream(stream) && !isSessionAuthenticated(sessionId)) {
                log.warn(
                        "Session {} attempted to subscribe to private stream '{}' without authentication",
                        sessionId,
                        stream);
                return false;
            }
            normalizedStreams.add(normalizeStream(stream));
        }

        synchronized (currentSubscriptions) {
            long newStreamsCount =
                    normalizedStreams.stream()
                            .distinct()
                            .filter(s -> !currentSubscriptions.contains(s))
                            .count();
            if (currentSubscriptions.size() + newStreamsCount
                    > properties.maxSubscriptionsPerConnection()) {
                log.warn(
                        "Session {} exceeded max subscriptions limit ({})",
                        sessionId,
                        properties.maxSubscriptionsPerConnection());
                return false;
            }

            for (String stream : normalizedStreams) {
                currentSubscriptions.add(stream);
                streamToSessions
                        .computeIfAbsent(stream, k -> ConcurrentHashMap.newKeySet())
                        .add(sessionId);
            }
        }

        log.debug("Session {} subscribed to {} stream(s)", sessionId, normalizedStreams.size());
        return true;
    }

    @Override
    public void unsubscribe(String sessionId, List<String> streams) {
        Set<String> currentSubscriptions = sessionToStreams.get(sessionId);
        if (currentSubscriptions == null || streams == null) {
            return;
        }

        synchronized (currentSubscriptions) {
            for (String stream : streams) {
                if (stream != null) {
                    String normalized = normalizeStream(stream);
                    currentSubscriptions.remove(normalized);
                    removeSessionFromStream(normalized, sessionId);
                }
            }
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
    public <T> void broadcast(String stream, T data) {
        String normalizedStream = normalizeStream(stream);
        Set<String> sessionIds = streamToSessions.get(normalizedStream);
        if (sessionIds == null || sessionIds.isEmpty()) {
            return;
        }

        String payload = serializePayload(normalizedStream, data);
        if (payload == null) {
            return;
        }

        for (String sessionId : sessionIds) {
            sendPayloadToSession(sessionId, payload);
        }
    }

    @Override
    public <T> void broadcastUser(String userId, String stream, T data) {
        Set<String> sessions = userToSessions.get(userId);
        if (sessions == null || sessions.isEmpty()) {
            return;
        }

        String normalizedStream = normalizeStream(stream);
        String payload = serializePayload(normalizedStream, data);
        if (payload == null) {
            return;
        }

        for (String sessionId : sessions) {
            Set<String> subscriptions = sessionToStreams.get(sessionId);
            if (subscriptions != null && subscriptions.contains(normalizedStream)) {
                sendPayloadToSession(sessionId, payload);
            }
        }
    }

    private <T> String serializePayload(String stream, T data) {
        try {
            return objectMapper.writeValueAsString(new StreamDataMessage<>(stream, data));
        } catch (JsonProcessingException e) {
            log.error("Failed to serialize stream data for stream {}", stream, e);
            return null;
        }
    }

    private void sendPayloadToSession(String sessionId, String payload) {
        Sinks.Many<String> sink = sessionSinks.get(sessionId);
        if (sink != null) {
            Sinks.EmitResult result = sink.tryEmitNext(payload);
            if (result == Sinks.EmitResult.FAIL_NON_SERIALIZED) {
                try {
                    sink.emitNext(
                            payload, Sinks.EmitFailureHandler.busyLooping(Duration.ofMillis(100)));
                } catch (Exception e) {
                    log.warn(
                            "Failed to emit message to session {} after retry: {}",
                            sessionId,
                            e.getMessage());
                }
            } else if (result == Sinks.EmitResult.FAIL_OVERFLOW) {
                log.warn("Slow consumer detected on session {}. Buffer overflowed.", sessionId);
                sink.tryEmitError(new IllegalStateException("Slow consumer buffer overflow"));
                unregisterSession(sessionId);
            } else if (result.isFailure() && result != Sinks.EmitResult.FAIL_TERMINATED) {
                log.warn("Failed to emit message to session {}: {}", sessionId, result);
            }
        }
    }

    @Override
    public void authenticateSession(String sessionId, String userId) {
        if (!sessionSinks.containsKey(sessionId)) {
            log.warn("Cannot authenticate unregistered session {}", sessionId);
            return;
        }
        String previousUserId = sessionToUser.put(sessionId, userId);
        if (previousUserId != null && !previousUserId.equals(userId)) {
            Set<String> oldSessions = userToSessions.get(previousUserId);
            if (oldSessions != null) {
                oldSessions.remove(sessionId);
                if (oldSessions.isEmpty()) {
                    userToSessions.remove(previousUserId, Collections.emptySet());
                }
            }
        }
        userToSessions.computeIfAbsent(userId, k -> ConcurrentHashMap.newKeySet()).add(sessionId);
        log.debug("Authenticated session {} for user {}", sessionId, userId);
    }

    @Override
    public boolean isSessionAuthenticated(String sessionId) {
        return sessionToUser.containsKey(sessionId);
    }

    @Override
    public Optional<String> getSessionUserId(String sessionId) {
        return Optional.ofNullable(sessionToUser.get(sessionId));
    }

    @Override
    public int getActiveSessionCount() {
        return sessionSinks.size();
    }

    @Override
    public boolean isSessionRegistered(String sessionId) {
        return sessionSinks.containsKey(sessionId);
    }

    private static String normalizeStream(String stream) {
        return stream != null ? stream.trim().toLowerCase(Locale.ROOT) : "";
    }

    private static boolean isValidStream(String stream) {
        if (stream == null || stream.isBlank()) {
            return false;
        }
        String normalized = normalizeStream(stream);
        return PUBLIC_STREAM_PATTERN.matcher(normalized).matches()
                || PRIVATE_STREAM_PATTERN.matcher(normalized).matches();
    }

    private static boolean isPrivateStream(String stream) {
        if (stream == null || stream.isBlank()) {
            return false;
        }
        return PRIVATE_STREAM_PATTERN.matcher(normalizeStream(stream)).matches();
    }
}
