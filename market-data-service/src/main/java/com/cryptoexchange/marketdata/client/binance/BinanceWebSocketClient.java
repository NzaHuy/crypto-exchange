package com.cryptoexchange.marketdata.client.binance;

import com.cryptoexchange.marketdata.client.binance.config.BinanceProperties;
import com.cryptoexchange.marketdata.client.binance.parser.BinanceStreamParser;
import com.cryptoexchange.marketdata.client.binance.reconnect.BackoffStrategy;
import com.cryptoexchange.marketdata.port.MarketDataStreamListener;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * High-performance WebSocket client connecting to Binance Public Combined Streams.
 *
 * <p>Implements Spring {@link SmartLifecycle}, handles ping/pong frames, proactive 23h50m rollover,
 * half-open socket detection via a 3-minute watchdog, and exponential backoff reconnection.
 */
@Component
@ConditionalOnProperty(name = "marketdata.provider", havingValue = "binance", matchIfMissing = true)
public class BinanceWebSocketClient implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(BinanceWebSocketClient.class);

    private final BinanceProperties properties;
    private final BinanceStreamParser parser;
    private final MarketDataStreamListener listener;
    private final HttpClient httpClient;
    private final BackoffStrategy backoffStrategy;

    private final AtomicReference<WebSocket> activeSocket = new AtomicReference<>();
    private final AtomicBoolean reconnecting = new AtomicBoolean(false);
    private final AtomicBoolean running = new AtomicBoolean(false);

    private ScheduledExecutorService scheduler;
    private ScheduledFuture<?> watchdogTask;
    private ScheduledFuture<?> rolloverTask;
    private volatile Instant lastMessageTime = Instant.now();

    public BinanceWebSocketClient(
            BinanceProperties properties,
            BinanceStreamParser parser,
            MarketDataStreamListener listener) {
        this(
                properties,
                parser,
                listener,
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build(),
                new BackoffStrategy(properties.getReconnect()));
    }

    public BinanceWebSocketClient(
            BinanceProperties properties,
            BinanceStreamParser parser,
            MarketDataStreamListener listener,
            HttpClient httpClient,
            BackoffStrategy backoffStrategy) {
        this.properties = Objects.requireNonNull(properties, "properties cannot be null");
        this.parser = Objects.requireNonNull(parser, "parser cannot be null");
        this.listener = Objects.requireNonNull(listener, "listener cannot be null");
        this.httpClient = Objects.requireNonNull(httpClient, "httpClient cannot be null");
        this.backoffStrategy =
                Objects.requireNonNull(backoffStrategy, "backoffStrategy cannot be null");
    }

    @Override
    public synchronized void start() {
        if (running.get()) {
            return;
        }

        if (!properties.isEnabled()) {
            log.info("Binance WebSocket client is disabled by configuration");
            return;
        }

        log.info("Starting Binance WebSocket client...");
        running.set(true);
        lastMessageTime = Instant.now();

        scheduler =
                Executors.newScheduledThreadPool(
                        2, Thread.ofVirtual().name("binance-ws-task-", 0).factory());

        connect();

        // Start watchdog task (runs every 30 seconds)
        watchdogTask =
                scheduler.scheduleWithFixedDelay(this::checkWatchdog, 30, 30, TimeUnit.SECONDS);

        // Schedule first rollover at 23h50m
        scheduleRollover(properties.getRolloverInterval());
    }

    @Override
    public synchronized void stop() {
        if (!running.get()) {
            return;
        }

        log.info("Stopping Binance WebSocket client...");
        running.set(false);

        if (watchdogTask != null) {
            watchdogTask.cancel(true);
        }
        if (rolloverTask != null) {
            rolloverTask.cancel(true);
        }

        WebSocket socket = activeSocket.getAndSet(null);
        if (socket != null) {
            try {
                socket.sendClose(WebSocket.NORMAL_CLOSURE, "Application shutting down")
                        .orTimeout(500, TimeUnit.MILLISECONDS)
                        .exceptionally(
                                ex -> {
                                    socket.abort();
                                    return null;
                                });
            } catch (Exception e) {
                socket.abort();
            }
        }

        if (scheduler != null && !scheduler.isShutdown()) {
            scheduler.shutdownNow();
        }

        backoffStrategy.reset();
        log.info("Binance WebSocket client stopped");
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    @Override
    public int getPhase() {
        return Integer.MAX_VALUE; // Start late, stop early
    }

    /** Initiates connection to the Binance Combined Stream. */
    void connect() {
        if (!running.get()) {
            return;
        }

        String streamUrl = properties.buildCombinedStreamUrl();
        log.info("Connecting to Binance Combined Stream URL: {}", streamUrl);

        httpClient
                .newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .buildAsync(URI.create(streamUrl), new StreamWebSocketListener(false))
                .whenComplete(
                        (webSocket, error) -> {
                            if (error != null) {
                                log.error(
                                        "Failed to connect to Binance WebSocket: {}",
                                        error.getMessage());
                                scheduleReconnect();
                            } else {
                                log.info("Successfully connected to Binance Combined Stream");
                                activeSocket.set(webSocket);
                                backoffStrategy.recordConnected();
                                lastMessageTime = Instant.now();
                                reconnecting.set(false);
                            }
                        });
    }

    /** Schedules a reconnection attempt with exponential backoff and full jitter. */
    synchronized void scheduleReconnect() {
        if (!running.get()) {
            return;
        }

        if (reconnecting.compareAndSet(false, true)) {
            Duration backoff = backoffStrategy.computeNextBackoff();
            int attempt = backoffStrategy.getAttemptCount();
            log.warn(
                    "Binance WebSocket disconnected. Scheduling reconnect attempt #{} in {} ms",
                    attempt,
                    backoff.toMillis());

            if (scheduler != null && !scheduler.isShutdown()) {
                scheduler.schedule(
                        () -> {
                            reconnecting.set(false);
                            connect();
                        },
                        backoff.toMillis(),
                        TimeUnit.MILLISECONDS);
            }
        }
    }

    /** Checks if the connection has been silent longer than {@code watchdogTimeout}. */
    void checkWatchdog() {
        if (!running.get()) {
            return;
        }

        Duration silence = Duration.between(lastMessageTime, Instant.now());
        if (silence.compareTo(properties.getWatchdogTimeout()) > 0) {
            log.warn(
                    "Binance WebSocket silence duration {} exceeded watchdog timeout {}. "
                            + "Possible half-open TCP socket. Aborting connection.",
                    silence,
                    properties.getWatchdogTimeout());

            WebSocket socket = activeSocket.getAndSet(null);
            if (socket != null) {
                socket.abort();
            }
            scheduleReconnect();
        }
    }

    /** Schedules connection rollover. */
    synchronized void scheduleRollover(Duration delay) {
        if (!running.get() || scheduler == null || scheduler.isShutdown()) {
            return;
        }

        rolloverTask =
                scheduler.schedule(this::executeRollover, delay.toMillis(), TimeUnit.MILLISECONDS);
    }

    /**
     * Executes proactive connection rollover (23h50m): Opens a new connection in parallel. Upon the
     * first valid message received, atomically swaps the active socket pointer and closes the old
     * connection.
     */
    void executeRollover() {
        if (!running.get()) {
            return;
        }

        log.info("Initiating proactive connection rollover at 23h50m...");
        String streamUrl = properties.buildCombinedStreamUrl();

        httpClient
                .newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .buildAsync(URI.create(streamUrl), new StreamWebSocketListener(true))
                .whenComplete(
                        (newSocket, error) -> {
                            if (error != null) {
                                log.error(
                                        "Rollover connection failed: {}. Retrying rollover in 1 minute",
                                        error.getMessage());
                                scheduleRollover(Duration.ofMinutes(1));
                            } else {
                                log.info(
                                        "New rollover connection established. Waiting for first data frame to cut over.");
                            }
                        });
    }

    public WebSocket getActiveSocket() {
        return activeSocket.get();
    }

    public Instant getLastMessageTime() {
        return lastMessageTime;
    }

    public BackoffStrategy getBackoffStrategy() {
        return backoffStrategy;
    }

    /**
     * WebSocket listener handling incoming text messages, ping/pong frames, and rollover cutover.
     */
    class StreamWebSocketListener implements WebSocket.Listener {

        private final AtomicBoolean isRolloverCandidate;
        private final StringBuilder textBuffer = new StringBuilder();

        StreamWebSocketListener(boolean isRolloverCandidate) {
            this.isRolloverCandidate = new AtomicBoolean(isRolloverCandidate);
        }

        @Override
        public void onOpen(WebSocket webSocket) {
            webSocket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            // Check if this socket is a rollover candidate waiting for its first message
            if (isRolloverCandidate.compareAndSet(true, false)) {
                WebSocket oldSocket = activeSocket.getAndSet(webSocket);
                log.info(
                        "Rollover verified with first message. Cutover complete. Closing previous connection.");
                if (oldSocket != null) {
                    try {
                        oldSocket.sendClose(WebSocket.NORMAL_CLOSURE, "Proactive Rollover");
                    } catch (Exception e) {
                        oldSocket.abort();
                    }
                }
                // Schedule next rollover at 23h50m
                scheduleRollover(properties.getRolloverInterval());
            }

            // Only process frames if this socket is the current active socket
            if (webSocket == activeSocket.get()) {
                lastMessageTime = Instant.now();
                textBuffer.append(data);

                if (last) {
                    String fullMessage = textBuffer.toString();
                    textBuffer.setLength(0);
                    parser.parseAndDispatch(fullMessage, listener);
                }
            }

            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onPing(WebSocket webSocket, ByteBuffer message) {
            if (webSocket == activeSocket.get()) {
                lastMessageTime = Instant.now();
                log.debug("Received ping from Binance, replying with pong immediately");
                webSocket.sendPong(message);
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onPong(WebSocket webSocket, ByteBuffer message) {
            if (webSocket == activeSocket.get()) {
                lastMessageTime = Instant.now();
                log.debug("Received pong from Binance");
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            log.info("WebSocket closed: code={}, reason={}", statusCode, reason);
            if (running.get() && webSocket == activeSocket.get()) {
                activeSocket.compareAndSet(webSocket, null);
                scheduleReconnect();
            }
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            log.error("WebSocket encountered error: {}", error.getMessage());
            if (running.get() && webSocket == activeSocket.get()) {
                activeSocket.compareAndSet(webSocket, null);
                scheduleReconnect();
            }
        }
    }
}
