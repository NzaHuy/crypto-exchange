package com.cryptoexchange.trading.snapshot;

import com.cryptoexchange.common.model.Symbol;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Stream;
import java.util.zip.CRC32;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Service managing crash-safe atomic snapshot serialization, CRC32 integrity verification, and
 * point-in-time recovery for trading pair matching engines.
 */
@Service
public class SnapshotService {

    private static final Logger log = LoggerFactory.getLogger(SnapshotService.class);
    private static final String SNAPSHOT_PREFIX = "snapshot-";
    private static final String SNAPSHOT_SUFFIX = ".json";
    private static final String BACKUP_SUFFIX = ".json.bak";

    private final ObjectMapper objectMapper;
    private final Path snapshotDirectory;
    private final boolean enabled;
    private final ConcurrentHashMap<Symbol, Object> symbolLocks = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Symbol, CompletableFuture<Void>> asyncQueues =
            new ConcurrentHashMap<>();
    private final ExecutorService virtualExecutor = Executors.newVirtualThreadPerTaskExecutor();

    public SnapshotService(
            ObjectMapper objectMapper,
            @Value("${trading.snapshot.directory:data/snapshots}") String snapshotDirectoryPath,
            @Value("${trading.snapshot.enabled:true}") boolean enabled) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.snapshotDirectory =
                Path.of(
                        Objects.requireNonNull(
                                snapshotDirectoryPath, "snapshotDirectoryPath must not be null"));
        this.enabled = enabled;
    }

    public Path getSnapshotDirectory() {
        return snapshotDirectory;
    }

    public boolean isEnabled() {
        return enabled;
    }

    /**
     * Synchronously persists a matching engine snapshot to disk with per-symbol serialization,
     * atomic write, fsync, and backup rotation.
     *
     * @param snapshot the matching engine snapshot to persist
     */
    public void saveSnapshot(MatchingEngineSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot must not be null");
        if (!enabled) {
            log.debug(
                    "Snapshot persistence is disabled. Skipping snapshot for {}",
                    snapshot.symbol());
            return;
        }

        Object lock = symbolLocks.computeIfAbsent(snapshot.symbol(), ignored -> new Object());
        synchronized (lock) {
            try {
                Files.createDirectories(snapshotDirectory);

                long checksum = computeChecksum(snapshot);
                MatchingEngineSnapshot signedSnapshot = snapshot.withChecksum(checksum);
                byte[] signedJson =
                        objectMapper
                                .writerWithDefaultPrettyPrinter()
                                .writeValueAsBytes(signedSnapshot);

                Path targetFile = resolveSnapshotFile(snapshot.symbol());
                Path tempFile = resolveTempFile(snapshot.symbol());
                Path backupFile = resolveBackupFile(snapshot.symbol());

                // 1. Write to temporary file
                Files.write(
                        tempFile,
                        signedJson,
                        StandardOpenOption.CREATE,
                        StandardOpenOption.TRUNCATE_EXISTING,
                        StandardOpenOption.WRITE);

                // 2. Fsync to physical disk
                try (FileChannel channel = FileChannel.open(tempFile, StandardOpenOption.WRITE)) {
                    channel.force(true);
                }

                // 3. Backup previous snapshot if exists
                if (Files.exists(targetFile)) {
                    Files.copy(targetFile, backupFile, StandardCopyOption.REPLACE_EXISTING);
                }

                // 4. Atomic rename to target file
                Files.move(
                        tempFile,
                        targetFile,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);

                log.info(
                        "Successfully persisted snapshot for {} (partition {}, offset {}, checksum {})",
                        snapshot.symbol(),
                        snapshot.kafkaPartition(),
                        snapshot.lastKafkaOffset(),
                        checksum);
            } catch (IOException e) {
                log.error("Failed to persist snapshot for {}", snapshot.symbol(), e);
                throw new IllegalStateException(
                        "Failed to persist snapshot for " + snapshot.symbol(), e);
            }
        }
    }

    /**
     * Asynchronously persists a matching engine snapshot in strict FIFO submission order per symbol
     * using Java 21 Virtual Threads, preventing older snapshots from overwriting newer ones.
     *
     * @param snapshot the matching engine snapshot to persist
     * @return CompletableFuture completing when write finishes
     */
    public CompletableFuture<Void> saveSnapshotAsync(MatchingEngineSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot must not be null");
        return asyncQueues.compute(
                snapshot.symbol(),
                (symbol, previous) -> {
                    CompletableFuture<Void> base =
                            (previous != null)
                                    ? previous.exceptionally(ignored -> null)
                                    : CompletableFuture.completedFuture(null);
                    return base.thenRunAsync(() -> saveSnapshot(snapshot), virtualExecutor);
                });
    }

    /**
     * Loads and verifies the latest valid snapshot for a symbol, falling back to backup if
     * corrupted.
     *
     * @param symbol trading pair symbol
     * @return Optional containing verified snapshot, or empty if none found
     */
    public Optional<MatchingEngineSnapshot> loadSnapshot(Symbol symbol) {
        Objects.requireNonNull(symbol, "symbol must not be null");

        Path targetFile = resolveSnapshotFile(symbol);
        Path backupFile = resolveBackupFile(symbol);

        // Try primary file
        Optional<MatchingEngineSnapshot> primary = readAndVerifySnapshot(targetFile);
        if (primary.isPresent()) {
            log.info(
                    "Loaded valid primary snapshot for {} at partition {} offset {}",
                    symbol,
                    primary.get().kafkaPartition(),
                    primary.get().lastKafkaOffset());
            return primary;
        }

        // Fallback to backup file
        Optional<MatchingEngineSnapshot> backup = readAndVerifySnapshot(backupFile);
        if (backup.isPresent()) {
            log.warn(
                    "Recovered valid snapshot for {} from backup file at partition {} offset {}",
                    symbol,
                    backup.get().kafkaPartition(),
                    backup.get().lastKafkaOffset());
            return backup;
        }

        log.info(
                "No valid snapshot found for {}. Matching engine will replay from beginning.",
                symbol);
        return Optional.empty();
    }

    /**
     * Discovers and loads all valid snapshots currently stored in the snapshot directory.
     *
     * @return map of symbol to verified snapshot
     */
    public Map<Symbol, MatchingEngineSnapshot> loadAllSnapshots() {
        Map<Symbol, MatchingEngineSnapshot> snapshots = new HashMap<>();
        for (Symbol symbol : discoverSnapshotSymbols()) {
            loadSnapshot(symbol).ifPresent(snapshot -> snapshots.put(symbol, snapshot));
        }
        return snapshots;
    }

    /**
     * Checks whether any symbol snapshot files exist on disk whose primary and backup copies are
     * both unreadable or corrupted.
     *
     * @return true if at least one symbol has snapshot files on disk but no valid recoverable
     *     snapshot
     */
    public boolean hasAnyCorruptedSnapshot() {
        for (Symbol symbol : discoverSnapshotSymbols()) {
            if (loadSnapshot(symbol).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private Set<Symbol> discoverSnapshotSymbols() {
        Set<Symbol> discoveredSymbols = new HashSet<>();
        if (!Files.isDirectory(snapshotDirectory)) {
            return discoveredSymbols;
        }
        try (Stream<Path> files = Files.list(snapshotDirectory)) {
            files.filter(Files::isRegularFile)
                    .map(path -> path.getFileName().toString())
                    .forEach(
                            fileName -> {
                                String rawSymbol = extractSymbolName(fileName);
                                if (rawSymbol != null) {
                                    try {
                                        discoveredSymbols.add(Symbol.of(rawSymbol));
                                    } catch (IllegalArgumentException e) {
                                        log.warn(
                                                "Ignoring snapshot file with invalid symbol name: {}",
                                                fileName);
                                    }
                                }
                            });
        } catch (IOException e) {
            log.warn("Failed to list snapshot directory {}: {}", snapshotDirectory, e.getMessage());
        }
        return discoveredSymbols;
    }

    @PreDestroy
    void shutdownExecutor() {
        virtualExecutor.close();
    }

    private Path resolveSnapshotFile(Symbol symbol) {
        return snapshotDirectory.resolve(SNAPSHOT_PREFIX + symbol.value() + SNAPSHOT_SUFFIX);
    }

    private Path resolveTempFile(Symbol symbol) {
        return snapshotDirectory.resolve(
                SNAPSHOT_PREFIX + symbol.value() + SNAPSHOT_SUFFIX + ".tmp");
    }

    private Path resolveBackupFile(Symbol symbol) {
        return snapshotDirectory.resolve(SNAPSHOT_PREFIX + symbol.value() + BACKUP_SUFFIX);
    }

    private static String extractSymbolName(String fileName) {
        if (!fileName.startsWith(SNAPSHOT_PREFIX)) {
            return null;
        }
        if (fileName.endsWith(SNAPSHOT_SUFFIX)) {
            return fileName.substring(
                    SNAPSHOT_PREFIX.length(), fileName.length() - SNAPSHOT_SUFFIX.length());
        }
        if (fileName.endsWith(BACKUP_SUFFIX)) {
            return fileName.substring(
                    SNAPSHOT_PREFIX.length(), fileName.length() - BACKUP_SUFFIX.length());
        }
        return null;
    }

    private Optional<MatchingEngineSnapshot> readAndVerifySnapshot(Path file) {
        if (!Files.exists(file)) {
            return Optional.empty();
        }

        try {
            byte[] fileBytes = Files.readAllBytes(file);
            MatchingEngineSnapshot loaded =
                    objectMapper.readValue(fileBytes, MatchingEngineSnapshot.class);

            if (loaded.version() != MatchingEngineSnapshot.CURRENT_VERSION) {
                log.error(
                        "Unsupported snapshot version {} in file {} (expected {})",
                        loaded.version(),
                        file,
                        MatchingEngineSnapshot.CURRENT_VERSION);
                return Optional.empty();
            }

            long calculatedChecksum = computeChecksum(loaded);
            if (calculatedChecksum != loaded.checksum()) {
                log.error(
                        "CRC32 mismatch in snapshot file {}: expected {}, calculated {}",
                        file,
                        loaded.checksum(),
                        calculatedChecksum);
                return Optional.empty();
            }

            return Optional.of(loaded);
        } catch (Exception e) {
            log.warn("Corrupted or unreadable snapshot file: {}", file, e);
            return Optional.empty();
        }
    }

    private long computeChecksum(MatchingEngineSnapshot snapshot) throws IOException {
        byte[] unsignedJson = objectMapper.writeValueAsBytes(snapshot.withChecksum(0L));
        CRC32 crc32 = new CRC32();
        crc32.update(unsignedJson);
        return crc32.getValue();
    }
}
