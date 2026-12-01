package com.cryptoexchange.trading.snapshot;

import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.model.Symbol;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.LongStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SnapshotServiceTest {

    private static final Symbol SYMBOL = Symbol.of("BTC_USDT");
    private ObjectMapper objectMapper;
    private SnapshotService snapshotService;

    @TempDir Path tempDir;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        snapshotService = new SnapshotService(objectMapper, tempDir.toString(), true);
    }

    private MatchingEngineSnapshot createSampleSnapshot(long offset) {
        RestingOrderDto bid =
                new RestingOrderDto(
                        1L,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        SYMBOL,
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        TimeInForce.GTC,
                        50_000_00000000L,
                        0L,
                        1_00000000L,
                        1_00000000L,
                        OrderStatus.NEW,
                        1000L);

        RestingOrderDto ask =
                new RestingOrderDto(
                        2L,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        SYMBOL,
                        OrderSide.SELL,
                        OrderType.LIMIT,
                        TimeInForce.GTC,
                        51_000_00000000L,
                        0L,
                        2_00000000L,
                        2_00000000L,
                        OrderStatus.NEW,
                        1001L);

        return new MatchingEngineSnapshot(
                MatchingEngineSnapshot.CURRENT_VERSION,
                SYMBOL,
                System.currentTimeMillis(),
                offset,
                10L,
                20L,
                50_500_00000000L,
                List.of(bid),
                List.of(ask),
                List.of(),
                List.of(),
                0L);
    }

    @Test
    @DisplayName("saveSnapshot and loadSnapshot restores identical state and valid CRC32")
    void saveAndLoadSnapshot() {
        MatchingEngineSnapshot snapshot = createSampleSnapshot(500L);
        snapshotService.saveSnapshot(snapshot);

        Path primaryFile = tempDir.resolve("snapshot-BTC_USDT.json");
        assertThat(Files.exists(primaryFile)).isTrue();

        Optional<MatchingEngineSnapshot> loadedOpt = snapshotService.loadSnapshot(SYMBOL);
        assertThat(loadedOpt).isPresent();

        MatchingEngineSnapshot loaded = loadedOpt.get();
        assertThat(loaded.version()).isEqualTo(snapshot.version());
        assertThat(loaded.symbol()).isEqualTo(snapshot.symbol());
        assertThat(loaded.lastKafkaOffset()).isEqualTo(500L);
        assertThat(loaded.tradeSequence()).isEqualTo(10L);
        assertThat(loaded.orderSequence()).isEqualTo(20L);
        assertThat(loaded.lastTradedPrice()).isEqualTo(50_500_00000000L);
        assertThat(loaded.bids()).hasSize(1);
        assertThat(loaded.asks()).hasSize(1);
        assertThat(loaded.checksum()).isNotZero();
    }

    @Test
    @DisplayName("saveSnapshotAsync saves snapshot in background virtual thread")
    void saveSnapshotAsync() {
        MatchingEngineSnapshot snapshot = createSampleSnapshot(600L);
        CompletableFuture<Void> future = snapshotService.saveSnapshotAsync(snapshot);
        future.join();

        Optional<MatchingEngineSnapshot> loadedOpt = snapshotService.loadSnapshot(SYMBOL);
        assertThat(loadedOpt).isPresent();
        assertThat(loadedOpt.get().lastKafkaOffset()).isEqualTo(600L);
    }

    @Test
    @DisplayName("saveSnapshot rotates previous file into .bak")
    void saveSnapshotRotatesBackup() {
        MatchingEngineSnapshot first = createSampleSnapshot(100L);
        snapshotService.saveSnapshot(first);

        MatchingEngineSnapshot second = createSampleSnapshot(200L);
        snapshotService.saveSnapshot(second);

        Path primaryFile = tempDir.resolve("snapshot-BTC_USDT.json");
        Path backupFile = tempDir.resolve("snapshot-BTC_USDT.json.bak");

        assertThat(Files.exists(primaryFile)).isTrue();
        assertThat(Files.exists(backupFile)).isTrue();

        Optional<MatchingEngineSnapshot> loadedOpt = snapshotService.loadSnapshot(SYMBOL);
        assertThat(loadedOpt).isPresent();
        assertThat(loadedOpt.get().lastKafkaOffset()).isEqualTo(200L);
    }

    @Test
    @DisplayName("loadSnapshot recovers from backup file when primary file is corrupted")
    void loadSnapshotFallsBackToBackupOnCorruptedPrimary() throws IOException {
        MatchingEngineSnapshot first = createSampleSnapshot(100L);
        snapshotService.saveSnapshot(first);

        MatchingEngineSnapshot second = createSampleSnapshot(200L);
        snapshotService.saveSnapshot(second);

        Path primaryFile = tempDir.resolve("snapshot-BTC_USDT.json");
        // Corrupt primary file by writing truncated data
        Files.writeString(primaryFile, "{ \"corrupted\": true, \"version\": ");

        Optional<MatchingEngineSnapshot> recoveredOpt = snapshotService.loadSnapshot(SYMBOL);
        assertThat(recoveredOpt).isPresent();
        assertThat(recoveredOpt.get().lastKafkaOffset()).isEqualTo(100L);
    }

    @Test
    @DisplayName("loadSnapshot returns empty when neither primary nor backup exists")
    void loadSnapshotReturnsEmptyWhenNoneExists() {
        Optional<MatchingEngineSnapshot> loadedOpt = snapshotService.loadSnapshot(SYMBOL);
        assertThat(loadedOpt).isEmpty();
    }

    @Test
    @DisplayName("loadSnapshot returns empty when both primary and backup are corrupted")
    void loadSnapshotReturnsEmptyWhenBothCorrupted() throws IOException {
        MatchingEngineSnapshot first = createSampleSnapshot(100L);
        snapshotService.saveSnapshot(first);
        MatchingEngineSnapshot second = createSampleSnapshot(200L);
        snapshotService.saveSnapshot(second);

        Files.writeString(tempDir.resolve("snapshot-BTC_USDT.json"), "invalid json");
        Files.writeString(tempDir.resolve("snapshot-BTC_USDT.json.bak"), "corrupted data");

        Optional<MatchingEngineSnapshot> loadedOpt = snapshotService.loadSnapshot(SYMBOL);
        assertThat(loadedOpt).isEmpty();
    }

    @Test
    @DisplayName("saveSnapshot does not write file when enabled is false")
    void saveSnapshotDisabled() {
        SnapshotService disabledService =
                new SnapshotService(objectMapper, tempDir.toString(), false);
        disabledService.saveSnapshot(createSampleSnapshot(100L));

        assertThat(Files.exists(tempDir.resolve("snapshot-BTC_USDT.json"))).isFalse();
    }

    @Test
    @DisplayName("loadAllSnapshots discovers and loads valid snapshots from directory")
    void loadAllSnapshotsDiscoversValidFiles() throws IOException {
        snapshotService.saveSnapshot(createSampleSnapshot(300L));
        Files.writeString(tempDir.resolve("unrelated.txt"), "ignore");
        Files.writeString(tempDir.resolve("snapshot-BAD_SYMBOL!.json"), "ignore");

        var all = snapshotService.loadAllSnapshots();
        assertThat(all).containsKey(SYMBOL);
        assertThat(all.get(SYMBOL).lastKafkaOffset()).isEqualTo(300L);
    }

    @Test
    @DisplayName("concurrent saveSnapshotAsync calls for same symbol execute in strict FIFO order")
    void concurrentSaveSnapshotAsyncIsSafe() {
        List<CompletableFuture<Void>> futures =
                LongStream.rangeClosed(1L, 10L)
                        .mapToObj(i -> snapshotService.saveSnapshotAsync(createSampleSnapshot(i)))
                        .toList();
        CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();

        Optional<MatchingEngineSnapshot> loadedOpt = snapshotService.loadSnapshot(SYMBOL);
        assertThat(loadedOpt).isPresent();
        assertThat(loadedOpt.get().lastKafkaOffset()).isEqualTo(10L);
    }

    @Test
    @DisplayName("loadSnapshot rejects unsupported snapshot version")
    void loadSnapshotRejectsUnsupportedVersion() throws IOException {
        MatchingEngineSnapshot badVersion =
                new MatchingEngineSnapshot(
                        99, SYMBOL, 1000L, 0, 100L, 0L, 0L, 0L, List.of(), List.of(), List.of(),
                        List.of(), 0L);
        byte[] json = objectMapper.writeValueAsBytes(badVersion);
        Files.write(tempDir.resolve("snapshot-BTC_USDT.json"), json);

        assertThat(snapshotService.loadSnapshot(SYMBOL)).isEmpty();
    }

    @Test
    @DisplayName("hasAnyCorruptedSnapshot detects unrecoverable snapshot files on disk")
    void hasAnyCorruptedSnapshotDetectsCorruptedFiles() throws IOException {
        snapshotService.saveSnapshot(createSampleSnapshot(100L));
        assertThat(snapshotService.hasAnyCorruptedSnapshot()).isFalse();

        Files.writeString(tempDir.resolve("snapshot-ETH_USDT.json"), "corrupt-primary");
        Files.writeString(tempDir.resolve("snapshot-ETH_USDT.json.bak"), "corrupt-backup");

        assertThat(snapshotService.hasAnyCorruptedSnapshot()).isTrue();
    }

    @Test
    @DisplayName("getters return configured values")
    void gettersReturnConfiguredValues() {
        assertThat(snapshotService.getSnapshotDirectory()).isEqualTo(tempDir);
        assertThat(snapshotService.isEnabled()).isTrue();
    }
}
