package dev.example.worldcore.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.example.worldcore.api.Box;
import dev.example.worldcore.api.StorageException;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class WriteBehindTest {

    private final AtomicLong now = new AtomicLong(1_000L);
    private final FakeStorage storage = new FakeStorage();
    private final CapturingHandler captured = new CapturingHandler();
    private final Logger logger = Logger.getAnonymousLogger();
    private final WorldRow world = new WorldRow(UUID.randomUUID(), "alpha", 1L, 512, true);
    private final WorldRow otherWorld = new WorldRow(UUID.randomUUID(), "beta", 2L, 512, true);
    private final PropertyId id = new PropertyId(world.id(), "ecosystem", "level");
    private final PropertyRow property = new PropertyRow(id, "DOUBLE", "2.5", 10L);
    private WriteBehind writeBehind;

    @BeforeEach
    void setUp() {
        logger.setUseParentHandlers(false);
        logger.addHandler(captured);
        writeBehind = new WriteBehind(storage, logger, now::get);
    }

    @AfterEach
    void tearDown() {
        storage.gate.release(1_000);
        writeBehind.close(Duration.ofSeconds(5));
    }

    @Test
    void threeFailuresThenSuccessLosesNothing() throws Exception {
        storage.failNext(new StorageException("disk 1"), new StorageException("disk 2"),
                new StorageException("disk 3"));
        writeBehind.put(world);
        writeBehind.put(property);

        runWrite("disk 1", 0);
        assertEquals(2, writeBehind.depth());
        assertEquals("disk 1", writeBehind.lastError().orElseThrow());
        runWrite("disk 2", 5_000);
        runWrite("disk 3", 10_000);
        runSuccessfulWrite(20_000);

        assertEquals(0, writeBehind.depth());
        assertFalse(writeBehind.lastError().isPresent());
        Snapshot saved = storage.loadAll();
        assertEquals(List.of(world), saved.worlds());
        assertEquals(List.of(property), saved.properties());
    }

    @Test
    void rowChangedWhileFailingWriteEndsAsNewerValue() throws Exception {
        storage.failNext(new StorageException("boom"));
        writeBehind.put(world);
        writeBehind.tick();
        nextAttempt();
        WorldRow newer = new WorldRow(world.id(), "renamed", 9L, 256, false);
        writeBehind.put(newer);

        assertFails(finishRunningWrite(), "boom");
        now.addAndGet(5_000);
        writeBehind.tick();
        assertEquals(newer, nextAttempt().worlds().get(world.id()));
        finishRunningWrite().get(5, TimeUnit.SECONDS);

        assertEquals(List.of(newer), storage.loadAll().worlds());
    }

    @Test
    void propertyRemovedWhileFailingWriteStaysRemoved() throws Exception {
        writeBehind.put(property);
        CompletableFuture<Void> seeded = writeBehind.flush();
        nextAttempt();
        storage.gate.release();
        seeded.get(5, TimeUnit.SECONDS);
        assertEquals(List.of(property), storage.loadAll().properties());

        storage.failNext(new StorageException("boom"));
        writeBehind.put(world);
        writeBehind.tick();
        nextAttempt();
        writeBehind.remove(id);
        assertFails(finishRunningWrite(), "boom");

        now.addAndGet(5_000);
        writeBehind.tick();
        assertEquals(Optional.empty(), nextAttempt().properties().get(id));
        finishRunningWrite().get(5, TimeUnit.SECONDS);

        assertTrue(storage.loadAll().properties().isEmpty());
    }

    @Test
    void aRegionRemovedWhileFailingWriteStaysRemovedAfterTheRetry() throws Exception {
        RegionRow overlay = overlayRow();
        writeBehind.put(overlay);
        CompletableFuture<Void> seeded = writeBehind.flush();
        nextAttempt();
        storage.gate.release();
        seeded.get(5, TimeUnit.SECONDS);
        assertEquals(List.of(overlay), storage.loadAll().regions());

        storage.failNext(new StorageException("boom"));
        writeBehind.put(world);
        writeBehind.tick();
        nextAttempt();
        writeBehind.removeRegion(overlay.id());
        assertFails(finishRunningWrite(), "boom");

        now.addAndGet(5_000);
        writeBehind.tick();
        assertEquals(Optional.empty(), nextAttempt().regions().get(overlay.id()));
        finishRunningWrite().get(5, TimeUnit.SECONDS);

        assertTrue(storage.loadAll().regions().isEmpty());
    }

    @Test
    void aRegionChangedAfterAQueuedDeleteIsSavedWithTheNewValue() throws Exception {
        RegionRow overlay = overlayRow();
        RegionRow renamed = new RegionRow(overlay.id(), overlay.world(), null, null, "Renamed",
                overlay.type(), overlay.owner(), overlay.createdAt(), null, overlay.box(), 2);
        writeBehind.put(overlay);
        CompletableFuture<Void> seeded = writeBehind.flush();
        nextAttempt();
        storage.gate.release();
        seeded.get(5, TimeUnit.SECONDS);

        writeBehind.removeRegion(overlay.id());
        writeBehind.put(renamed);
        CompletableFuture<Void> saved = writeBehind.flush();
        assertEquals(renamed, nextAttempt().regions().get(overlay.id()).orElseThrow());
        storage.gate.release();
        saved.get(5, TimeUnit.SECONDS);

        assertEquals(List.of(renamed), storage.loadAll().regions());
    }

    private RegionRow overlayRow() {
        return new RegionRow(UUID.randomUUID(), world.id(), null, null, "Camp", "worldcore:settlement", "worldcore",
                10L, null, new Box(0, -64, 0, 9, 319, 9), 1);
    }

    @Test
    void tickWaitsForRetryDelayThenWritesWithDoublingDelayCappedAtFiveMinutes() throws Exception {
        storage.failNext(9, new StorageException("boom"));
        writeBehind.put(world);
        runWrite("boom", 0);

        long[] delays = {5_000, 10_000, 20_000, 40_000, 80_000, 160_000, 300_000, 300_000};
        for (long delay : delays) {
            now.addAndGet(delay - 1);
            writeBehind.tick();
            assertNull(storage.attempts.poll(100, TimeUnit.MILLISECONDS),
                    "a retry came before " + delay + " ms had passed");
            runWrite("boom", 1);
        }
        runSuccessfulWrite(300_000);
        assertEquals(List.of(world), storage.loadAll().worlds());
    }

    @Test
    void flushDuringRunningWriteCoversRowsPutAfterThatWriteStarted() throws Exception {
        writeBehind.put(world);
        writeBehind.tick();
        nextAttempt();
        writeBehind.put(otherWorld);
        CompletableFuture<Void> covered = writeBehind.flush();

        storage.gate.release();
        Batch second = nextAttempt();
        assertEquals(Set.of(otherWorld.id()), second.worlds().keySet());
        assertFalse(covered.isDone());
        storage.gate.release();

        covered.get(5, TimeUnit.SECONDS);
        assertEquals(Set.of(world, otherWorld), Set.copyOf(storage.loadAll().worlds()));
    }

    @Test
    void sameErrorIsLoggedOnceUntilASuccessClearsIt() throws Exception {
        storage.failNext(3, new StorageException("disk full"));
        writeBehind.put(world);
        runWrite("disk full", 0);
        runWrite("disk full", 5_000);
        runWrite("disk full", 10_000);
        assertEquals(1, captured.severeCount());

        runSuccessfulWrite(20_000);
        storage.failNext(new StorageException("disk full"));
        writeBehind.put(otherWorld);
        runWrite("disk full", 5_000);
        assertEquals(2, captured.severeCount());
    }

    @Test
    void errorThrownByStorageDoesNotLeaveWriterStuck() throws Exception {
        storage.failNext(new AssertionError("broken"));
        writeBehind.put(world);
        runWrite("broken", 0);
        assertEquals("broken", writeBehind.lastError().orElseThrow());

        runSuccessfulWrite(5_000);
        assertEquals(0, writeBehind.depth());
        assertEquals(List.of(world), storage.loadAll().worlds());
    }

    @Test
    void closeSavesTheRemainder() throws Exception {
        storage.gate.release(100);
        writeBehind.put(world);
        writeBehind.remove(id);
        writeBehind.put(property);

        assertEquals(List.of(), writeBehind.close(Duration.ofSeconds(5)));
        Snapshot saved = storage.loadAll();
        assertEquals(List.of(world), saved.worlds());
        assertEquals(List.of(property), saved.properties());
        assertTrue(storage.isClosed());
    }

    @Test
    void closeReportsRowsThatCannotBeSavedAndTriesAtMostTwice() throws Exception {
        storage.failNext(100, new StorageException("down"));
        storage.gate.release(100);
        writeBehind.put(world);
        writeBehind.remove(id);

        List<String> unsaved = writeBehind.close(Duration.ofSeconds(5));
        assertEquals(2, unsaved.size());
        assertEquals(2, storage.attempts.size());
        assertTrue(storage.loadAll().worlds().isEmpty());
        assertTrue(storage.isClosed());
    }

    @Test
    void closeGivesUpOnAStuckWriteAndReportsEverythingUnsaved() throws Exception {
        writeBehind.put(world);
        writeBehind.tick();
        nextAttempt();
        // The write of the world now hangs, and these two wait behind it.
        writeBehind.put(property);
        writeBehind.put(new IgnoredVillageRow(world.id(), 3, -4));

        long start = System.nanoTime();
        List<String> unsaved = writeBehind.close(Duration.ofMillis(200));

        assertTrue(System.nanoTime() - start < Duration.ofSeconds(4).toNanos(), "close must respect its limit");
        assertEquals(3, unsaved.size(), unsaved.toString());
        assertTrue(unsaved.stream().anyMatch(line -> line.startsWith("world " + world.id())));
        assertTrue(unsaved.stream().anyMatch(line -> line.startsWith("property ecosystem:level")));
        assertTrue(unsaved.stream().anyMatch(line -> line.contains("village") && line.contains("3, -4")));
        assertFalse(storage.isClosed(), "the hanging write may still use the database");
        assertEquals(1, captured.severeCount());
    }

    @Test
    void putAfterCloseThrows() {
        writeBehind.close(Duration.ofSeconds(5));
        assertThrows(IllegalStateException.class, () -> writeBehind.put(world));
    }

    @Test
    void historyRowsSurviveFailedWritesWithoutLossDuplicatesOrReordering() throws Exception {
        HistoryRow first = new HistoryRow(world.id(), "alpha:raid", 1L, "one", "alpha:k1");
        HistoryRow second = new HistoryRow(world.id(), "alpha:raid", 2L, "two", "alpha:k2");
        HistoryRow third = new HistoryRow(world.id(), "alpha:raid", 3L, "three", "alpha:k3");
        HistoryRow fourth = new HistoryRow(world.id(), "alpha:raid", 4L, "four", "alpha:k4");
        storage.failNext(new StorageException("disk"));
        writeBehind.put(first);
        writeBehind.put(second);
        writeBehind.put(third);
        assertEquals(3, writeBehind.depth());

        runWrite("disk", 0);
        writeBehind.put(fourth);
        assertEquals(4, writeBehind.depth());

        now.addAndGet(5_000);
        writeBehind.tick();
        Batch retry = nextAttempt();
        finishRunningWrite().get(5, TimeUnit.SECONDS);
        assertEquals(List.of(first, second, third, fourth), retry.history());
        assertEquals(0, writeBehind.depth());
        assertEquals(List.of(fourth, third, second, first), storage.history(List.of(world.id()), 10));
    }

    @Test
    void aFailedHistoryRowIsNotDuplicatedByANewerRowWithTheSameKey() throws Exception {
        HistoryRow original = new HistoryRow(world.id(), "alpha:raid", 1L, "original", "alpha:k1");
        HistoryRow repeat = new HistoryRow(world.id(), "alpha:raid", 2L, "repeat", "alpha:k1");
        storage.failNext(new StorageException("disk"));
        writeBehind.put(original);
        runWrite("disk", 0);
        writeBehind.put(repeat);

        now.addAndGet(5_000);
        writeBehind.tick();
        assertEquals(List.of(original), nextAttempt().history());
        finishRunningWrite().get(5, TimeUnit.SECONDS);
    }

    @Test
    void readHistoryDoesNotBlockAndSeesRowsPutJustBefore() throws Exception {
        HistoryRow row = new HistoryRow(world.id(), "alpha:raid", 1L, "just now", "alpha:k1");
        writeBehind.put(row);
        CompletableFuture<List<HistoryRow>> read = writeBehind.readHistory(Set.of(world.id()), 10);
        assertFalse(read.isDone());

        nextAttempt();
        storage.gate.release();
        assertEquals(List.of(row), read.get(5, TimeUnit.SECONDS));
    }

    @Test
    void readHistoryFailsWhenRecentRowsCannotBeSaved() throws Exception {
        storage.failNext(new StorageException("disk"));
        writeBehind.put(new HistoryRow(world.id(), "alpha:raid", 1L, "lost", "alpha:k1"));
        CompletableFuture<List<HistoryRow>> read = writeBehind.readHistory(Set.of(world.id()), 10);
        nextAttempt();
        storage.gate.release();
        ExecutionException failure = assertThrows(ExecutionException.class, () -> read.get(5, TimeUnit.SECONDS));
        assertTrue(failure.getCause() instanceof StorageException, String.valueOf(failure.getCause()));
    }

    @Test
    void readHistoryIsRejectedAfterClose() {
        writeBehind.close(Duration.ofSeconds(5));
        assertThrows(IllegalStateException.class, () -> writeBehind.readHistory(Set.of(world.id()), 10));
    }

    /** Starts a write at the given time, expects it to fail, and checks the message. */
    private void runWrite(String message, long waitMillis) throws InterruptedException {
        now.addAndGet(waitMillis);
        writeBehind.tick();
        nextAttempt();
        assertFails(finishRunningWrite(), message);
    }

    /** Starts a write at the given time and expects it to succeed. */
    private void runSuccessfulWrite(long waitMillis) throws Exception {
        now.addAndGet(waitMillis);
        writeBehind.tick();
        nextAttempt();
        finishRunningWrite().get(5, TimeUnit.SECONDS);
    }

    private Batch nextAttempt() throws InterruptedException {
        Batch batch = storage.attempts.poll(5, TimeUnit.SECONDS);
        assertNotNull(batch, "expected a write attempt");
        return batch;
    }

    /** Attaches a flush to the running write, lets it finish, and returns the flush. */
    private CompletableFuture<Void> finishRunningWrite() {
        CompletableFuture<Void> waiting = writeBehind.flush();
        storage.gate.release();
        return waiting;
    }

    private static void assertFails(CompletableFuture<Void> future, String messagePart) {
        ExecutionException failure = assertThrows(ExecutionException.class,
                () -> future.get(5, TimeUnit.SECONDS));
        assertInstanceOf(StorageException.class, failure.getCause());
        assertTrue(failure.getCause().getMessage().contains(messagePart),
                failure.getCause().getMessage());
    }

    /** Storage that records each attempt, waits for a permit, then fails or saves in memory. */
    private static final class FakeStorage implements Storage {

        final BlockingQueue<Batch> attempts = new LinkedBlockingQueue<>();
        final Semaphore gate = new Semaphore(0);
        private final Deque<Throwable> failures = new ArrayDeque<>();
        private final Map<UUID, WorldRow> worlds = new HashMap<>();
        private final Map<UUID, RegionRow> regions = new HashMap<>();
        private final Map<PropertyId, PropertyRow> properties = new HashMap<>();
        private final List<HistoryRow> historyRows = new ArrayList<>();
        private final Set<String> historyKeys = new HashSet<>();
        private boolean closed;

        synchronized void failNext(Throwable... errors) {
            failures.addAll(List.of(errors));
        }

        synchronized void failNext(int count, Throwable error) {
            for (int i = 0; i < count; i++) {
                failures.add(error);
            }
        }

        synchronized boolean isClosed() {
            return closed;
        }

        @Override
        public synchronized Snapshot loadAll() {
            return new Snapshot(List.copyOf(worlds.values()), List.copyOf(regions.values()),
                    List.copyOf(properties.values()), List.of(), List.of(), Set.of());
        }

        @Override
        public void backUpTo(java.nio.file.Path file) {
            throw new UnsupportedOperationException("not used by this test");
        }

        @Override
        public java.nio.file.Path backupFolder() {
            throw new UnsupportedOperationException("not used by this test");
        }

        @Override
        public int deleteHistoryBefore(String type, long before) {
            throw new UnsupportedOperationException("not used by this test");
        }

        @Override
        public int deleteHistory(String namespace) throws StorageException {
            throw new UnsupportedOperationException("not used by this test");
        }

        @Override
        public void write(Batch batch) throws StorageException {
            attempts.add(batch);
            gate.acquireUninterruptibly();
            Throwable failure = nextFailure();
            if (failure instanceof Error error) {
                throw error;
            }
            if (failure instanceof StorageException storageFailure) {
                throw storageFailure;
            }
            apply(batch);
        }

        private synchronized Throwable nextFailure() {
            return failures.poll();
        }

        @Override
        public synchronized List<HistoryRow> history(Collection<UUID> targets, int limit) {
            List<HistoryRow> found = new ArrayList<>();
            for (HistoryRow row : historyRows) {
                if (targets.contains(row.target())) {
                    found.add(row);
                }
            }
            Collections.reverse(found);
            found.sort(Comparator.comparingLong(HistoryRow::happenedAt).reversed());
            return List.copyOf(found.subList(0, Math.min(limit, found.size())));
        }

        private synchronized void apply(Batch batch) {
            worlds.putAll(batch.worlds());
            for (Map.Entry<UUID, Optional<RegionRow>> entry : batch.regions().entrySet()) {
                if (entry.getValue().isPresent()) {
                    regions.put(entry.getKey(), entry.getValue().get());
                } else {
                    regions.remove(entry.getKey());
                }
            }
            for (HistoryRow row : batch.history()) {
                if (historyKeys.add(row.idempotencyKey())) {
                    historyRows.add(row);
                }
            }
            for (Map.Entry<PropertyId, Optional<PropertyRow>> entry : batch.properties().entrySet()) {
                if (entry.getValue().isPresent()) {
                    properties.put(entry.getKey(), entry.getValue().get());
                } else {
                    properties.remove(entry.getKey());
                }
            }
        }

        @Override
        public synchronized void close() {
            closed = true;
        }
    }

    /** Collects log records in memory. */
    private final class CapturingHandler extends Handler {

        private final List<LogRecord> records = new CopyOnWriteArrayList<>();

        @Override
        public void publish(LogRecord record) {
            records.add(record);
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }

        long severeCount() {
            return records.stream().filter(record -> record.getLevel() == Level.SEVERE).count();
        }
    }
}
