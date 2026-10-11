package com.cryptoexchange.marketdata.client.binance;

import com.cryptoexchange.marketdata.client.binance.config.BinanceProperties;
import com.cryptoexchange.marketdata.client.binance.parser.BinanceStreamParser;
import com.cryptoexchange.marketdata.client.binance.reconnect.BackoffStrategy;
import com.cryptoexchange.marketdata.port.MarketDataStreamListener;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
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
    private final AtomicReference<ScheduledFuture<?>> candidateTimeoutTask =
            new AtomicReference<>();
    private volatile Instant lastMessageTime = Instant.now();

    @Autowired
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
        ScheduledFuture<?> timeoutTask = candidateTimeoutTask.getAndSet(null);
        if (timeoutTask != null) {
            timeoutTask.cancel(true);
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
                                        log.debug(
                                                "WebSocket close timed out or failed, aborting: {}",
                                                ex.getMessage());
                                        socket.abort();
                                        return null;
                                    });
                }
            } catch (Exception e) {
                log.debug("Failed to send WebSocket close, aborting: {}", e.getMessage());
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

        openWebSocket(createSession(false))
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

    /** Opens an asynchronous WebSocket connection for the given session. */
    private CompletableFuture<WebSocket> openWebSocket(BinanceStreamSession session) {
        String streamUrl = properties.buildCombinedStreamUrl();
        return httpClient
                .newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .buildAsync(URI.create(streamUrl), session);
    }

    BinanceStreamSession createSession(boolean isCandidate) {
        return new BinanceStreamSession(
                parser,
                listener,
                activeSocket::get,
                isCandidate,
                webSocket -> {
                    if (!isCandidate) {
                        activeSocket.set(webSocket);
                    } else {
                        candidateSocket.set(webSocket);
                    }
                },
                time -> this.lastMessageTime = time,
                this::handleRolloverCutover,
                this::handleDisconnection);
    }

    void handleRolloverCutover(WebSocket newSocket) {
        cancelCandidateTimeoutTask();
        WebSocket oldSocket = activeSocket.getAndSet(newSocket);
        candidateSocket.compareAndSet(newSocket, null);
        log.info(
                "Rollover verified with complete valid message. Cutover complete. Closing previous connection.");
        closeSocket(oldSocket, "Rollover");
        backoffStrategy.recordConnected();
        scheduleRollover(properties.getRolloverInterval());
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

        openWebSocket(createSession(true))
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
                                scheduleCandidateTimeout(Duration.ofSeconds(30));
                            }
                        });
    }

    synchronized void scheduleCandidateTimeout(Duration timeout) {
        if (!running.get() || scheduler == null || scheduler.isShutdown()) {
            return;
        }
        cancelCandidateTimeoutTask();
        candidateTimeoutTask.set(
                scheduler.schedule(
                        () -> Thread.startVirtualThread(this::handleCandidateTimeout),
                        timeout.toMillis(),
                        TimeUnit.MILLISECONDS));
    }

    private void cancelCandidateTimeoutTask() {
        ScheduledFuture<?> task = candidateTimeoutTask.getAndSet(null);
        if (task != null && !task.isDone()) {
            task.cancel(false);
        }
    }

    void handleCandidateTimeout() {
        if (!running.get()) {
            return;
        }
        WebSocket candidate = candidateSocket.getAndSet(null);
        if (candidate != null) {
            log.warn(
                    "Rollover candidate socket timed out after 30s without receiving valid frame. "
                            + "Aborting candidate socket and retrying rollover in 1 minute.");
            closeSocket(candidate, "Candidate probe timeout");
            scheduleRollover(Duration.ofMinutes(1));
        }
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
            cancelCandidateTimeoutTask();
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

    /** Package-private hook used by unit tests to inject active socket state. */
    void setActiveSocketForTesting(WebSocket socket) {
        this.activeSocket.set(socket);
    }

    /** Package-private hook used by unit tests to inject last message timestamp. */
    void setLastMessageTimeForTesting(Instant time) {
        this.lastMessageTime = time;
    }

    /** Package-private hook used by unit tests to inject candidate socket state. */
    void setCandidateSocketForTesting(WebSocket socket) {
        this.candidateSocket.set(socket);
    }

    /** Package-private hook used by unit tests to inject candidate timeout task. */
    void setCandidateTimeoutTaskForTesting(ScheduledFuture<?> task) {
        this.candidateTimeoutTask.set(task);
    }

    ScheduledFuture<?> getCandidateTimeoutTask() {
        return candidateTimeoutTask.get();
    }

    /** Package-private hook used by unit tests to inject running state. */
    void setRunningForTesting(boolean running) {
        this.running.set(running);
    }
}
