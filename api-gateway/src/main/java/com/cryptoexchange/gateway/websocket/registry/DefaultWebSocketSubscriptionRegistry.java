package com.cryptoexchange.gateway.websocket.registry;

import com.cryptoexchange.gateway.websocket.config.GatewayWebSocketProperties;
import com.cryptoexchange.gateway.websocket.model.StreamDataMessage;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
    private static final String ACCOUNT_AUTH_STREAM = "account@auth";
    private static final Map<String, String> SESSION_EXPIRED_EVENT =
            Map.of("event", "SESSION_EXPIRED");

    private record SessionAuth(String userId, Instant expiresAt) {}

    private final ObjectMapper objectMapper;
    private final GatewayWebSocketProperties properties;
    private final Clock clock;
    private final ConcurrentMap<String, Set<String>> sessionToStreams = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Set<String>> streamToSessions = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Sinks.Many<String>> sessionSinks =
            new ConcurrentHashMap<>();
    private final ConcurrentMap<String, SessionAuth> sessionToAuth = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, String> sessionBoundUser = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Set<String>> userToSessions = new ConcurrentHashMap<>();

    public DefaultWebSocketSubscriptionRegistry(
            ObjectMapper objectMapper, GatewayWebSocketProperties properties, Clock clock) {
        this.objectMapper = objectMapper.copy();
        this.properties = properties != null ? properties : GatewayWebSocketProperties.DEFAULT;
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    @Override
    public Sinks.Many<String> createSessionSink() {
        return Sinks.many().multicast().onBackpressureBuffer(properties.bufferCapacity(), false);
    }

    @Override
    public Sinks.Many<String> registerSession(String sessionId) {
        Sinks.Many<String> sink = createSessionSink();
        registerSession(sessionId, sink);
        return sink;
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
            synchronized (subscribedStreams) {
                for (String stream : subscribedStreams) {
                    removeSessionFromStream(stream, sessionId);
                }
                subscribedStreams.clear();
            }
        }
        SessionAuth auth = sessionToAuth.remove(sessionId);
        if (auth != null) {
            removeSessionFromUser(auth.userId(), sessionId);
        }
        sessionBoundUser.remove(sessionId);
        sessionSinks.remove(sessionId);
        log.debug("Unregistered WebSocket session {}", sessionId);
    }

    @Override
    public SubscriptionResult subscribe(String sessionId, List<String> streams) {
        Set<String> currentSubscriptions = sessionToStreams.get(sessionId);
        if (currentSubscriptions == null) {
            return SubscriptionResult.SESSION_NOT_FOUND;
        }
        if (streams == null || streams.isEmpty()) {
            return SubscriptionResult.INVALID_STREAM;
        }

        List<String> normalizedStreams = new ArrayList<>(streams.size());
        for (String stream : streams) {
            if (!isValidStream(stream)) {
                log.warn(
                        "Session {} attempted to subscribe to invalid stream '{}'",
                        sessionId,
                        stream);
                return SubscriptionResult.INVALID_STREAM;
            }
            normalizedStreams.add(normalizeStream(stream));
        }

        boolean hasPrivateStream =
                normalizedStreams.stream()
                        .anyMatch(DefaultWebSocketSubscriptionRegistry::isPrivateStream);
        if (hasPrivateStream && !isSessionAuthenticated(sessionId)) {
            log.warn(
                    "Session {} attempted to subscribe to private stream without authentication",
                    sessionId);
            return SubscriptionResult.UNAUTHORIZED;
        }

        synchronized (currentSubscriptions) {
            if (!sessionSinks.containsKey(sessionId)) {
                log.warn("Session {} is no longer registered; aborting subscribe", sessionId);
                return SubscriptionResult.SESSION_NOT_FOUND;
            }

            if (hasPrivateStream && !hasNonExpiredAuth(sessionId)) {
                log.warn(
                        "Session {} authentication expired before private stream subscribe completed",
                        sessionId);
                return SubscriptionResult.UNAUTHORIZED;
            }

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
                return SubscriptionResult.LIMIT_EXCEEDED;
            }

            for (String stream : normalizedStreams) {
                currentSubscriptions.add(stream);
                // Private streams are isolated to user sessions; never add to global
                // streamToSessions
                if (!isPrivateStream(stream)) {
                    streamToSessions
                            .computeIfAbsent(stream, k -> ConcurrentHashMap.newKeySet())
                            .add(sessionId);
                }
            }
        }

        log.debug("Session {} subscribed to {} stream(s)", sessionId, normalizedStreams.size());
        return SubscriptionResult.SUCCESS;
    }

    @Override
    public UnsubscribeResult unsubscribe(String sessionId, List<String> streams) {
        if (sessionId == null) {
            return UnsubscribeResult.SESSION_NOT_FOUND;
        }
        if (streams == null || streams.isEmpty()) {
            return UnsubscribeResult.INVALID_STREAM;
        }

        for (String stream : streams) {
            if (!isValidStream(stream)) {
                log.warn(
                        "Session {} attempted to unsubscribe from invalid stream '{}'",
                        sessionId,
                        stream);
                return UnsubscribeResult.INVALID_STREAM;
            }
        }

        Set<String> currentSubscriptions = sessionToStreams.get(sessionId);
        if (currentSubscriptions == null || !sessionSinks.containsKey(sessionId)) {
            log.warn("Session {} is not registered; cannot unsubscribe", sessionId);
            return UnsubscribeResult.SESSION_NOT_FOUND;
        }

        synchronized (currentSubscriptions) {
            for (String stream : streams) {
                String normalized = normalizeStream(stream);
                currentSubscriptions.remove(normalized);
                removeSessionFromStream(normalized, sessionId);
            }
        }
        log.debug("Session {} unsubscribed from {} stream(s)", sessionId, streams.size());
        return UnsubscribeResult.SUCCESS;
    }

    private void removeSessionFromStream(String stream, String sessionId) {
        if (isPrivateStream(stream)) {
            return;
        }
        removeSessionFromMap(streamToSessions, stream, sessionId);
    }

    private void removeSessionFromUser(String userId, String sessionId) {
        removeSessionFromMap(userToSessions, userId, sessionId);
    }

    private static void removeSessionFromMap(
            ConcurrentMap<String, Set<String>> map, String key, String sessionId) {
        map.computeIfPresent(
                key,
                (k, sessions) -> {
                    sessions.remove(sessionId);
                    return sessions.isEmpty() ? null : sessions;
                });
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
        if (isPrivateStream(stream)) {
            log.warn(
                    "Refusing to broadcast private stream '{}' globally. Use broadcastUser() instead.",
                    stream);
            return;
        }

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
            sendToSession(sessionId, payload);
        }
    }

    @Override
    public boolean hasSubscribers(String stream) {
        if (stream == null || stream.isBlank() || isPrivateStream(stream)) {
            return false;
        }
        Set<String> sessions = streamToSessions.get(normalizeStream(stream));
        return sessions != null && !sessions.isEmpty();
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
            SessionAuth auth = resolveActiveAuth(sessionId);
            if (auth == null || !auth.userId().equals(userId)) {
                continue;
            }
            Set<String> subscriptions = sessionToStreams.get(sessionId);
            if (subscriptions != null && subscriptions.contains(normalizedStream)) {
                sendToSession(sessionId, payload);
            }
        }
    }

    private <T> String serializePayload(String stream, T data) {
        try {
            Object payloadData = data;
            if (data instanceof String str) {
                String trimmed = str.trim();
                if ((trimmed.startsWith("{") && trimmed.endsWith("}"))
                        || (trimmed.startsWith("[") && trimmed.endsWith("]"))) {
                    payloadData = objectMapper.readTree(trimmed);
                }
            }
            return objectMapper.writeValueAsString(new StreamDataMessage<>(stream, payloadData));
        } catch (JsonProcessingException e) {
            log.error("Failed to serialize stream data for stream {}", stream, e);
            return null;
        }
    }

    @Override
    public boolean sendToSession(String sessionId, String payload) {
        Sinks.Many<String> sink = sessionSinks.get(sessionId);
        if (sink == null) {
            return false;
        }

        synchronized (sink) {
            Sinks.EmitResult result = sink.tryEmitNext(payload);
            if (result == Sinks.EmitResult.FAIL_OVERFLOW) {
                log.warn("Slow consumer detected on session {}. Buffer overflowed.", sessionId);
                sink.tryEmitError(new IllegalStateException("Slow consumer buffer overflow"));
                unregisterSession(sessionId);
                return false;
            } else if (result.isFailure() && result != Sinks.EmitResult.FAIL_TERMINATED) {
                log.warn("Failed to emit message to session {}: {}", sessionId, result);
                return false;
            }
            return result.isSuccess();
        }
    }

    @Override
    public AuthSessionResult authenticateSession(
            String sessionId, String userId, Instant expiresAt) {
        if (!sessionSinks.containsKey(sessionId)) {
            log.warn("Cannot authenticate unregistered session {}", sessionId);
            return AuthSessionResult.SESSION_NOT_FOUND;
        }
        if (userId == null
                || userId.isBlank()
                || expiresAt == null
                || !expiresAt.isAfter(clock.instant())) {
            log.warn(
                    "Rejecting authentication for session {}: missing userId or expired deadline",
                    sessionId);
            deauthenticateSession(sessionId);
            return AuthSessionResult.EXPIRED;
        }

        String boundUser = sessionBoundUser.putIfAbsent(sessionId, userId);
        if (boundUser != null && !boundUser.equals(userId)) {
            log.warn(
                    "Rejected cross-user AUTH attempt on session {} (bound to another user)",
                    sessionId);
            deauthenticateSession(sessionId);
            return AuthSessionResult.USER_MISMATCH;
        }

        sessionToAuth.put(sessionId, new SessionAuth(userId, expiresAt));
        userToSessions.computeIfAbsent(userId, k -> ConcurrentHashMap.newKeySet()).add(sessionId);
        log.debug("Authenticated session {} for user {} until {}", sessionId, userId, expiresAt);
        return AuthSessionResult.AUTHENTICATED;
    }

    @Override
    public void deauthenticateSession(String sessionId) {
        SessionAuth auth = sessionToAuth.remove(sessionId);
        if (auth != null) {
            removeSessionFromUser(auth.userId(), sessionId);
            purgePrivateStreams(sessionId);
            log.debug("De-authenticated session {} and purged private streams", sessionId);
        }
    }

    @Override
    public int expireStaleSessions() {
        Instant now = clock.instant();
        int expiredCount = 0;
        for (Map.Entry<String, SessionAuth> entry : sessionToAuth.entrySet()) {
            SessionAuth auth = entry.getValue();
            if (!auth.expiresAt().isAfter(now) && expireSession(entry.getKey(), auth)) {
                expiredCount++;
            }
        }
        return expiredCount;
    }

    private boolean hasNonExpiredAuth(String sessionId) {
        SessionAuth auth = sessionToAuth.get(sessionId);
        return auth != null && auth.expiresAt().isAfter(clock.instant());
    }

    private SessionAuth resolveActiveAuth(String sessionId) {
        SessionAuth auth = sessionToAuth.get(sessionId);
        if (auth == null) {
            return null;
        }
        if (!auth.expiresAt().isAfter(clock.instant())) {
            expireSession(sessionId, auth);
            return null;
        }
        return auth;
    }

    private boolean expireSession(String sessionId, SessionAuth expectedAuth) {
        if (!sessionToAuth.remove(sessionId, expectedAuth)) {
            return false;
        }
        removeSessionFromUser(expectedAuth.userId(), sessionId);
        purgePrivateStreams(sessionId);
        log.info(
                "WebSocket session {} authentication expired for user {}; private streams purged",
                sessionId,
                expectedAuth.userId());
        String payload = serializePayload(ACCOUNT_AUTH_STREAM, SESSION_EXPIRED_EVENT);
        if (payload != null) {
            sendToSession(sessionId, payload);
        }
        return true;
    }

    private void purgePrivateStreams(String sessionId) {
        Set<String> streams = sessionToStreams.get(sessionId);
        if (streams != null) {
            synchronized (streams) {
                streams.removeIf(DefaultWebSocketSubscriptionRegistry::isPrivateStream);
            }
        }
    }

    @Override
    public boolean isSessionAuthenticated(String sessionId) {
        return resolveActiveAuth(sessionId) != null;
    }

    @Override
    public Optional<String> getSessionUserId(String sessionId) {
        SessionAuth auth = resolveActiveAuth(sessionId);
        return auth != null ? Optional.of(auth.userId()) : Optional.empty();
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
