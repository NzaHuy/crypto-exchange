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
import java.util.concurrent.CompletableFuture;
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
    private final AtomicReference<WebSocket> candidateSocket = new AtomicReference<>();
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
                HttpClient.newBuilder()
                        .executor(Executors.newVirtualThreadPerTaskExecutor())
                        .connectTimeout(Duration.ofSeconds(10))
                        .build(),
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

        log.info("Starting Binance WebSocket client...");
        running.set(true);
        lastMessageTime = Instant.now();

        // Platform thread scheduler dispatching lightweight virtual threads (JEP 444 compliant)
        scheduler =
                Executors.newSingleThreadScheduledExecutor(
                        runnable ->
                                Thread.ofPlatform()
                                        .name("binance-ws-scheduler")
                                        .daemon()
                                        .unstarted(runnable));

        connect();

        // Start watchdog task (runs every 30 seconds)
        watchdogTask =
                scheduler.scheduleWithFixedDelay(
                        () -> Thread.startVirtualThread(this::checkWatchdog),
                        30,
                        30,
                        TimeUnit.SECONDS);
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

        closeSocket(activeSocket.getAndSet(null), "Application shutting down");
        closeSocket(candidateSocket.getAndSet(null), "Application shutting down");

        if (scheduler != null && !scheduler.isShutdown()) {
            scheduler.shutdownNow();
        }

        backoffStrategy.reset();
        log.info("Binance WebSocket client stopped");
    }

    private void closeSocket(WebSocket socket, String reason) {
        if (socket != null) {
            try {
                CompletableFuture<WebSocket> closeFuture =
                        socket.sendClose(WebSocket.NORMAL_CLOSURE, reason);
                if (closeFuture != null) {
                    closeFuture
                            .orTimeout(500, TimeUnit.MILLISECONDS)
                            .exceptionally(
                                    ex -> {
                                        socket.abort();
                                        return null;
                                    });
                }
            } catch (Exception e) {
                socket.abort();
            }
        }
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

        openWebSocket(new StreamWebSocketListener(false))
                .whenComplete(
                        (webSocket, error) -> {
                            if (error != null) {
                                log.error(
                                        "Failed to connect to Binance WebSocket: {}",
                                        error.getMessage());
                                reconnecting.set(false);
                                scheduleReconnect();
                            } else {
                                log.info("Successfully connected to Binance Combined Stream");
                                activeSocket.set(webSocket);
                                backoffStrategy.recordConnected();
                                lastMessageTime = Instant.now();
                                reconnecting.set(false);
                                scheduleRollover(properties.getRolloverInterval());
                            }
                        });
    }

    /** Opens an asynchronous WebSocket connection for the given listener. */
    private CompletableFuture<WebSocket> openWebSocket(StreamWebSocketListener listener) {
        String streamUrl = properties.buildCombinedStreamUrl();
        return httpClient
                .newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .buildAsync(URI.create(streamUrl), listener);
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
                        () -> Thread.startVirtualThread(this::connect),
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

    /** Schedules connection rollover, canceling any existing scheduled rollover task. */
    synchronized void scheduleRollover(Duration delay) {
        if (!running.get() || scheduler == null || scheduler.isShutdown()) {
            return;
        }

        if (rolloverTask != null && !rolloverTask.isDone()) {
            rolloverTask.cancel(false);
        }

        rolloverTask =
                scheduler.schedule(
                        () -> Thread.startVirtualThread(this::executeRollover),
                        delay.toMillis(),
                        TimeUnit.MILLISECONDS);
    }

    /**
     * Executes proactive connection rollover (23h50m): Opens a new connection in parallel. Upon the
     * first valid parsed message received on the new connection, atomically swaps the active socket
     * pointer and closes the old connection.
     */
    void executeRollover() {
        if (!running.get()) {
            return;
        }

        log.info("Initiating proactive connection rollover at 23h50m...");

        openWebSocket(new StreamWebSocketListener(true))
                .whenComplete(
                        (newSocket, error) -> {
                            if (error != null) {
                                log.error(
                                        "Rollover connection failed: {}. Retrying rollover in 1 minute",
                                        error.getMessage());
                                scheduleRollover(Duration.ofMinutes(1));
                            } else {
                                log.info(
                                        "New rollover connection established. Waiting for first complete data frame to cut over.");
                            }
                        });
    }

    private void handleDisconnection(WebSocket webSocket, String reason, Throwable error) {
        if (error != null) {
            log.error("WebSocket encountered error: {}", error.getMessage());
        } else {
            log.info("WebSocket closed: reason={}", reason);
        }

        if (webSocket == candidateSocket.get()) {
            log.warn(
                    "Rollover candidate socket disconnected before cutover, retrying rollover in 1 minute");
            candidateSocket.compareAndSet(webSocket, null);
            scheduleRollover(Duration.ofMinutes(1));
            return;
        }

        if (running.get() && webSocket == activeSocket.get()) {
            activeSocket.compareAndSet(webSocket, null);
            scheduleReconnect();
        }
    }

    public WebSocket getActiveSocket() {
        return activeSocket.get();
    }

    public WebSocket getCandidateSocket() {
        return candidateSocket.get();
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
            if (!isRolloverCandidate.get()) {
                activeSocket.set(webSocket);
            } else {
                candidateSocket.set(webSocket);
            }
            webSocket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            boolean isActive = (webSocket == activeSocket.get());
            boolean isCandidate = isRolloverCandidate.get();

            if (isActive || isCandidate) {
                lastMessageTime = Instant.now();
                textBuffer.append(data);

                if (last) {
                    String fullMessage = textBuffer.toString();
                    textBuffer.setLength(0);

                    // Cutover on first valid frame probe without duplicate dispatch to listener
                    if (isCandidate) {
                        boolean validMessage = parser.isValidFrame(fullMessage);
                        if (validMessage && isRolloverCandidate.compareAndSet(true, false)) {
                            WebSocket oldSocket = activeSocket.getAndSet(webSocket);
                            candidateSocket.compareAndSet(webSocket, null);
                            log.info(
                                    "Rollover verified with complete valid message. Cutover complete. Closing previous connection.");
                            closeSocket(oldSocket, "Rollover");
                            backoffStrategy.recordConnected();
                            scheduleRollover(properties.getRolloverInterval());
                        }
                    } else if (isActive) {
                        parser.parseAndDispatch(fullMessage, listener);
                    }
                }
            }

            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onPing(WebSocket webSocket, ByteBuffer message) {
            webSocket.request(1);
            if (webSocket == activeSocket.get() || isRolloverCandidate.get()) {
                lastMessageTime = Instant.now();
                log.debug("Received ping from Binance, replying with pong immediately");
                return webSocket.sendPong(message);
            }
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
            handleDisconnection(webSocket, "code=" + statusCode + ", reason=" + reason, null);
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            handleDisconnection(webSocket, "error", error);
        }
    }
}
