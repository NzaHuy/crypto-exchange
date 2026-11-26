package com.cryptoexchange.trading.snapshot;

import com.cryptoexchange.common.model.Symbol;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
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

    private final ObjectMapper objectMapper;
    private final Path snapshotDirectory;
    private final boolean enabled;
    private final int retentionCount;

    public SnapshotService(
            ObjectMapper objectMapper,
            @Value("${trading.snapshot.directory:data/snapshots}") String snapshotDirectoryPath,
            @Value("${trading.snapshot.enabled:true}") boolean enabled,
            @Value("${trading.snapshot.retention-count:2}") int retentionCount) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.snapshotDirectory =
                Path.of(
                        Objects.requireNonNull(
                                snapshotDirectoryPath, "snapshotDirectoryPath must not be null"));
        this.enabled = enabled;
        this.retentionCount = retentionCount;
    }

    public Path getSnapshotDirectory() {
        return snapshotDirectory;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public int getRetentionCount() {
        return retentionCount;
    }

    /**
     * Synchronously persists a matching engine snapshot to disk with atomic write, fsync, and
     * backup rotation.
     *
     * @param snapshot the matching engine snapshot to persist
     */
    public void saveSnapshot(MatchingEngineSnapshot snapshot) {
        if (!enabled) {
            log.debug(
                    "Snapshot persistence is disabled. Skipping snapshot for {}",
                    snapshot.symbol());
            return;
        }
        Objects.requireNonNull(snapshot, "snapshot must not be null");

        try {
            Files.createDirectories(snapshotDirectory);

            byte[] unsignedJson = objectMapper.writeValueAsBytes(snapshot.withChecksum(0L));
            CRC32 crc32 = new CRC32();
            crc32.update(unsignedJson);
            long checksum = crc32.getValue();

            MatchingEngineSnapshot signedSnapshot = snapshot.withChecksum(checksum);
            byte[] signedJson =
                    objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(signedSnapshot);

            String baseName = "snapshot-" + snapshot.symbol().value() + ".json";
            Path targetFile = snapshotDirectory.resolve(baseName);
            Path tempFile = snapshotDirectory.resolve(baseName + ".tmp");
            Path backupFile = snapshotDirectory.resolve(baseName + ".bak");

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
                    "Successfully persisted snapshot for {} at offset {} (checksum: {})",
                    snapshot.symbol(),
                    snapshot.lastKafkaOffset(),
                    checksum);
        } catch (IOException e) {
            log.error("Failed to persist snapshot for {}", snapshot.symbol(), e);
            throw new IllegalStateException(
                    "Failed to persist snapshot for " + snapshot.symbol(), e);
        }
    }

    /**
     * Asynchronously persists a matching engine snapshot using a Java 21 Virtual Thread.
     *
     * @param snapshot the matching engine snapshot to persist
     * @return CompletableFuture completing when write finishes
     */
    public CompletableFuture<Void> saveSnapshotAsync(MatchingEngineSnapshot snapshot) {
        CompletableFuture<Void> future = new CompletableFuture<>();
        Thread.ofVirtual()
                .name("snapshot-writer-" + snapshot.symbol().value())
                .start(
                        () -> {
                            try {
                                saveSnapshot(snapshot);
                                future.complete(null);
                            } catch (Exception e) {
                                future.completeExceptionally(e);
                            }
                        });
        return future;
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

        String baseName = "snapshot-" + symbol.value() + ".json";
        Path targetFile = snapshotDirectory.resolve(baseName);
        Path backupFile = snapshotDirectory.resolve(baseName + ".bak");

        // Try primary file
        Optional<MatchingEngineSnapshot> primary = readAndVerifySnapshot(targetFile);
        if (primary.isPresent()) {
            log.info(
                    "Loaded valid primary snapshot for {} at offset {}",
                    symbol,
                    primary.get().lastKafkaOffset());
            return primary;
        }

        // Fallback to backup file
        Optional<MatchingEngineSnapshot> backup = readAndVerifySnapshot(backupFile);
        if (backup.isPresent()) {
            log.warn(
                    "Recovered valid snapshot for {} from backup file at offset {}",
                    symbol,
                    backup.get().lastKafkaOffset());
            return backup;
        }

        log.info(
                "No valid snapshot found for {}. Matching engine will replay from beginning.",
                symbol);
        return Optional.empty();
    }

    private Optional<MatchingEngineSnapshot> readAndVerifySnapshot(Path file) {
        if (!Files.exists(file)) {
            return Optional.empty();
        }

        try {
            byte[] fileBytes = Files.readAllBytes(file);
            MatchingEngineSnapshot loaded =
                    objectMapper.readValue(fileBytes, MatchingEngineSnapshot.class);

            byte[] unsignedJson = objectMapper.writeValueAsBytes(loaded.withChecksum(0L));
            CRC32 crc32 = new CRC32();
            crc32.update(unsignedJson);
            long calculatedChecksum = crc32.getValue();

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
}
