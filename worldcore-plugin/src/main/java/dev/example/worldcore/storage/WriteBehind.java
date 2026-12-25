package dev.example.worldcore.storage;

import dev.example.worldcore.api.StorageException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Keeps changes in memory and saves them to a {@link Storage} on one background thread.
 *
 * <p>The main thread calls {@link #put}, {@link #remove} and {@link #tick}, and never waits for
 * I/O. A failed batch goes back to the pending changes without overwriting anything changed since,
 * and is retried after a delay that doubles up to five minutes.
 */
public final class WriteBehind {

    private static final long INITIAL_RETRY_MILLIS = 5_000L;
    private static final long MAX_RETRY_MILLIS = 300_000L;

    private final Storage storage;
    private final Logger logger;
    private final LongSupplier clock;
    private final ExecutorService writer = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "WorldCore-Storage");
        thread.setDaemon(false);
        return thread;
    });
    private final Object lock = new Object();

    // All fields below are guarded by lock.
    private Map<UUID, WorldRow> pendingWorlds = new HashMap<>();
    private Map<UUID, Optional<RegionRow>> pendingRegions = new HashMap<>();
    private Map<PropertyId, Optional<PropertyRow>> pendingProperties = new HashMap<>();
    private Map<ConditionId, Optional<ConditionRow>> pendingConditions = new HashMap<>();
    private Map<TagRow, Boolean> pendingTags = new HashMap<>();
    /** History rows in recording order, not yet saved. */
    private List<HistoryRow> pendingHistory = new ArrayList<>();
    private Set<IgnoredVillageRow> pendingVillages = new HashSet<>();
    private Map<UUID, PlayerRow> pendingPlayers = new HashMap<>();
    /** The batch being written, or null when no write is running. */
    private Batch inFlight;
    /** The change count when the in-flight batch was taken. */
    private long inFlightSeq;
    /** Counts every put and remove, so a flush knows which changes it must wait for. */
    private long changeSeq;
    private final List<Waiter> waiters = new ArrayList<>();
    private boolean closed;
    private long backoffMillis;
    private long retryAtMillis;
    private String lastErrorMessage;
    private final Set<String> loggedErrors = new HashSet<>();

    /** A flush call waiting for every change up to {@code target} to be saved. */
    private record Waiter(long target, CompletableFuture<Void> future) {
    }

    /**
     * Creates the write-behind queue. Starts no thread until the first write.
     *
     * @param storage where batches are saved
     * @param logger receives failure reports
     * @param clock current time in epoch milliseconds, used for retry delays
     */
    public WriteBehind(Storage storage, Logger logger, LongSupplier clock) {
        this.storage = Objects.requireNonNull(storage, "storage");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Queues a world. A later put of the same world replaces this one.
     *
     * @param row the world
     * @throws IllegalStateException if the queue is closed
     */
    public void put(WorldRow row) {
        Objects.requireNonNull(row, "row");
        synchronized (lock) {
            requireOpen();
            pendingWorlds.put(row.id(), row);
            changeSeq++;
        }
    }

    /**
     * Queues a region. A later put of the same region replaces this one.
     *
     * @param row the region
     * @throws IllegalStateException if the queue is closed
     */
    public void put(RegionRow row) {
        Objects.requireNonNull(row, "row");
        synchronized (lock) {
            requireOpen();
            pendingRegions.put(row.id(), Optional.of(row));
            changeSeq++;
        }
    }

    /**
     * Queues the deletion of a region. A later put of the same region replaces this one.
     *
     * @param id the region to delete
     * @throws IllegalStateException if the queue is closed
     */
    public void removeRegion(UUID id) {
        Objects.requireNonNull(id, "id");
        synchronized (lock) {
            requireOpen();
            pendingRegions.put(id, Optional.empty());
            changeSeq++;
        }
    }

    /**
     * Queues a property value. A later put or remove of the same property replaces this one.
     *
     * @param row the property
     * @throws IllegalStateException if the queue is closed
     */
    public void put(PropertyRow row) {
        Objects.requireNonNull(row, "row");
        synchronized (lock) {
            requireOpen();
            pendingProperties.put(row.id(), Optional.of(row));
            changeSeq++;
        }
    }

    /**
     * Queues the deletion of a property.
     *
     * @param id the property to delete
     * @throws IllegalStateException if the queue is closed
     */
    public void remove(PropertyId id) {
        Objects.requireNonNull(id, "id");
        synchronized (lock) {
            requireOpen();
            pendingProperties.put(id, Optional.empty());
            changeSeq++;
        }
    }

    /**
     * Queues a condition. A later put or remove of the same condition replaces this one.
     *
     * @param row the condition
     * @throws IllegalStateException if the queue is closed
     */
    public void put(ConditionRow row) {
        Objects.requireNonNull(row, "row");
        synchronized (lock) {
            requireOpen();
            pendingConditions.put(row.id(), Optional.of(row));
            changeSeq++;
        }
    }

    /**
     * Queues the deletion of a condition.
     *
     * @param id the condition to delete
     * @throws IllegalStateException if the queue is closed
     */
    public void remove(ConditionId id) {
        Objects.requireNonNull(id, "id");
        synchronized (lock) {
            requireOpen();
            pendingConditions.put(id, Optional.empty());
            changeSeq++;
        }
    }

    /**
     * Queues a region tag. A later put or remove of the same tag replaces this one.
     *
     * @param row the tag
     * @throws IllegalStateException if the queue is closed
     */
    public void put(TagRow row) {
        Objects.requireNonNull(row, "row");
        synchronized (lock) {
            requireOpen();
            pendingTags.put(row, true);
            changeSeq++;
        }
    }

    /**
     * Queues the removal of a region tag.
     *
     * @param row the tag to remove
     * @throws IllegalStateException if the queue is closed
     */
    public void remove(TagRow row) {
        Objects.requireNonNull(row, "row");
        synchronized (lock) {
            requireOpen();
            pendingTags.put(row, false);
            changeSeq++;
        }
    }

    /**
     * Queues an ignored village. Putting the same village twice saves it once.
     *
     * @param row the village to ignore
     * @throws IllegalStateException if the queue is closed
     */
    public void put(IgnoredVillageRow row) {
        Objects.requireNonNull(row, "row");
        synchronized (lock) {
            requireOpen();
            pendingVillages.add(row);
            changeSeq++;
        }
    }

    /**
     * Queues a player's name. A later put of the same player replaces this one.
     *
     * @throws IllegalStateException if the queue is closed
     */
    public void put(PlayerRow row) {
        Objects.requireNonNull(row, "row");
        synchronized (lock) {
            requireOpen();
            pendingPlayers.put(row.id(), row);
            changeSeq++;
        }
    }

    /**
     * Queues a history row. Rows are saved in the order they were queued; a row whose key is already
     * stored is skipped when it is saved.
     *
     * @param row the history row
     * @throws IllegalStateException if the queue is closed
     */
    public void put(HistoryRow row) {
        Objects.requireNonNull(row, "row");
        synchronized (lock) {
            requireOpen();
            pendingHistory.add(row);
            changeSeq++;
        }
    }

    /**
     * Saves every change put before this call, then reads history rows on the writer thread. The caller
     * does not wait for the read.
     *
     * @param targets the world or region ids to read
     * @param limit the most rows to return
     * @return a future of the rows, newest first; it fails with a {@link StorageException} if the changes
     *     put before this call cannot be saved, and with an {@link IllegalStateException} if the queue
     *     closes first
     * @throws IllegalStateException if the queue is closed
     */
    public CompletableFuture<List<HistoryRow>> readHistory(Collection<UUID> targets, int limit) {
        Objects.requireNonNull(targets, "targets");
        synchronized (lock) {
            requireOpen();
        }
        List<UUID> copy = List.copyOf(targets);
        CompletableFuture<List<HistoryRow>> result = new CompletableFuture<>();
        flush().whenComplete((ignored, failure) -> {
            if (failure != null) {
                result.completeExceptionally(failure instanceof CompletionException && failure.getCause() != null
                        ? failure.getCause() : failure);
                return;
            }
            try {
                writer.execute(() -> readOnWriter(copy, limit, result));
            } catch (RejectedExecutionException e) {
                result.completeExceptionally(new IllegalStateException("WorldCore storage is closed", e));
            }
        });
        return result;
    }

    /**
     * Saves every change put before this call, then deletes the history rows of a namespace on the
     * writer thread. The caller does not wait for the delete.
     *
     * @param namespace the namespace whose history rows are deleted
     * @return a future of the number of rows deleted; it fails with a {@link StorageException} if the
     *     changes put before this call cannot be saved or the delete fails, and with an
     *     {@link IllegalStateException} if the queue closes first
     * @throws IllegalStateException if the queue is closed
     */
    public CompletableFuture<Integer> deleteHistoryBefore(String type, long before) {
        Objects.requireNonNull(type, "type");
        return afterFlush("delete old WorldCore history", () -> storage.deleteHistoryBefore(type, before));
    }

    /** Deletes the history of one namespace, after the changes queued before the call are saved. */
    public CompletableFuture<Integer> deleteHistory(String namespace) {
        Objects.requireNonNull(namespace, "namespace");
        return afterFlush("delete WorldCore history", () -> storage.deleteHistory(namespace));
    }

    /**
     * Saves every change put before this call, then copies the database on the writer thread.
     *
     * @return a future that completes when the file is written; it fails like {@link #deleteHistory}
     * @throws IllegalStateException if the queue is closed
     */
    public CompletableFuture<Void> backUpTo(Path file) {
        return afterFlush("back WorldCore up", () -> {
            storage.backUpTo(file);
            return null;
        });
    }

    /** The folder that backups go to. It need not exist. */
    public Path backupFolder() {
        return storage.backupFolder();
    }

    /** Storage work that returns a result. */
    private interface StorageCall<T> {
        T run() throws StorageException;
    }

    /** Saves the pending changes, then runs the work on the writer thread. */
    private <T> CompletableFuture<T> afterFlush(String what, StorageCall<T> work) {
        synchronized (lock) {
            requireOpen();
        }
        CompletableFuture<T> result = new CompletableFuture<>();
        flush().whenComplete((ignored, failure) -> {
            if (failure != null) {
                result.completeExceptionally(failure instanceof CompletionException && failure.getCause() != null
                        ? failure.getCause() : failure);
                return;
            }
            try {
                writer.execute(() -> runOnWriter(what, work, result));
            } catch (RejectedExecutionException e) {
                result.completeExceptionally(new IllegalStateException("WorldCore storage is closed", e));
            }
        });
        return result;
    }

    /**
     * Starts a write if changes are pending, no write is running and any retry delay has passed.
     * Never waits for I/O. Call it regularly from the main thread.
     */
    public void tick() {
        Batch batch;
        synchronized (lock) {
            if (closed || inFlight != null || !hasPending()
                    || clock.getAsLong() < retryAtMillis) {
                return;
            }
            batch = takePendingLocked();
        }
        start(batch);
    }

    /**
     * Saves everything put before this call. Starts a write now, ignoring any retry delay, unless
     * one is already running; in that case the pending changes are written straight after it.
     *
     * @return a future that completes when those changes are saved, or completes exceptionally
     *     with a {@link StorageException} if a write fails
     */
    public CompletableFuture<Void> flush() {
        CompletableFuture<Void> future = new CompletableFuture<>();
        Batch batch = null;
        synchronized (lock) {
            if (inFlight == null && !hasPending()) {
                return CompletableFuture.completedFuture(null);
            }
            waiters.add(new Waiter(changeSeq, future));
            if (inFlight == null) {
                batch = takePendingLocked();
            }
        }
        if (batch != null) {
            start(batch);
        }
        return future;
    }

    /**
     * Counts the changes not yet saved, including the ones being written.
     *
     * @return pending changes plus changes being written
     */
    public int depth() {
        synchronized (lock) {
            return pendingSize() + (inFlight == null ? 0 : inFlight.size());
        }
    }

    /**
     * Returns the message of the last failed write. The next successful write clears it.
     *
     * @return the message, if the last write failed
     */
    public Optional<String> lastError() {
        synchronized (lock) {
            return Optional.ofNullable(lastErrorMessage);
        }
    }

    /**
     * Stops accepting changes, saves what is left within the limit, stops the writer thread and
     * closes the storage. A failed final write is tried at most twice.
     *
     * @param limit the longest time to spend saving
     * @return a description of every change that could not be saved; empty if all were saved
     */
    public List<String> close(Duration limit) {
        long deadline = System.nanoTime() + limit.toNanos();
        synchronized (lock) {
            closed = true;
        }
        boolean finished = flushWithinLimit(deadline);
        writer.shutdown();
        finished = finished && awaitWriterStop(deadline);
        if (!finished) {
            // The storage may still be in use, so it must stay open.
            logger.severe("WorldCore storage did not finish within " + limit
                    + "; leaving the database open.");
            return describeUnsaved();
        }
        try {
            storage.close();
        } catch (StorageException e) {
            logger.log(Level.SEVERE, "Could not close the WorldCore database", e);
        }
        return describeUnsaved();
    }

    private void requireOpen() {
        if (closed) {
            throw new IllegalStateException("WorldCore storage is closed");
        }
    }

    private boolean hasPending() {
        return !pendingWorlds.isEmpty() || !pendingRegions.isEmpty() || !pendingProperties.isEmpty()
                || !pendingConditions.isEmpty() || !pendingTags.isEmpty() || !pendingHistory.isEmpty()
                || !pendingVillages.isEmpty() || !pendingPlayers.isEmpty();
    }

    private int pendingSize() {
        return pendingWorlds.size() + pendingRegions.size() + pendingProperties.size()
                + pendingConditions.size() + pendingTags.size() + pendingHistory.size() + pendingVillages.size()
                + pendingPlayers.size();
    }

    private boolean isIdle() {
        synchronized (lock) {
            return inFlight == null && !hasPending();
        }
    }

    /** Moves the pending changes into a new in-flight batch. Call only while holding lock. */
    private Batch takePendingLocked() {
        Batch batch = new Batch(pendingWorlds, pendingRegions, pendingProperties,
                pendingConditions, pendingTags, pendingHistory, List.copyOf(pendingVillages),
                List.copyOf(pendingPlayers.values()));
        pendingWorlds = new HashMap<>();
        pendingRegions = new HashMap<>();
        pendingProperties = new HashMap<>();
        pendingConditions = new HashMap<>();
        pendingTags = new HashMap<>();
        pendingHistory = new ArrayList<>();
        pendingVillages = new HashSet<>();
        pendingPlayers = new HashMap<>();
        inFlight = batch;
        inFlightSeq = changeSeq;
        return batch;
    }

    /** Hands a batch that was just taken to the writer thread. Call without holding lock. */
    private void start(Batch batch) {
        try {
            writer.execute(() -> writeLoop(batch));
        } catch (RejectedExecutionException e) {
            onFailed(e);
        }
    }

    /** Runs on the writer thread: writes one batch, then the next one if a flush is waiting. */
    private void writeLoop(Batch first) {
        Batch batch = first;
        while (batch != null) {
            Throwable failure = null;
            try {
                storage.write(batch);
            } catch (Throwable t) {
                failure = t;
            }
            if (failure == null) {
                batch = onSaved();
            } else {
                onFailed(failure);
                batch = null;
            }
        }
    }

    /**
     * Records a successful write and completes the flushes it covers.
     *
     * @return the next batch to write, if a flush is still waiting for changes made after it
     */
    private Batch onSaved() {
        List<Waiter> done = new ArrayList<>();
        Batch next = null;
        synchronized (lock) {
            long savedSeq = inFlightSeq;
            inFlight = null;
            backoffMillis = 0;
            retryAtMillis = 0;
            lastErrorMessage = null;
            loggedErrors.clear();
            waiters.removeIf(waiter -> {
                if (waiter.target() <= savedSeq) {
                    done.add(waiter);
                    return true;
                }
                return false;
            });
            if (!waiters.isEmpty()) {
                if (hasPending()) {
                    next = takePendingLocked();
                } else {
                    done.addAll(waiters);
                    waiters.clear();
                }
            }
        }
        for (Waiter waiter : done) {
            waiter.future().complete(null);
        }
        return next;
    }

    /** Runs on the writer thread: reads history rows after the writes queued before it. */
    private void readOnWriter(List<UUID> targets, int limit, CompletableFuture<List<HistoryRow>> result) {
        try {
            result.complete(storage.history(targets, limit));
        } catch (StorageException e) {
            result.completeExceptionally(e);
        } catch (RuntimeException e) {
            result.completeExceptionally(new StorageException("Could not read WorldCore history", e));
        }
    }

    /** Runs on the writer thread, after the writes queued before it. */
    private static <T> void runOnWriter(String what, StorageCall<T> work, CompletableFuture<T> result) {
        try {
            result.complete(work.run());
        } catch (StorageException e) {
            result.completeExceptionally(e);
        } catch (RuntimeException e) {
            result.completeExceptionally(new StorageException("Could not " + what, e));
        }
    }

    /** Puts a failed batch back, sets the retry delay, logs it and fails the waiting flushes. */
    private void onFailed(Throwable failure) {
        String message = failure.getMessage() != null
                ? failure.getMessage() : failure.getClass().getName();
        String key = failure.getClass().getName() + ": " + message;
        StorageException error = failure instanceof StorageException storageFailure
                ? storageFailure
                : new StorageException("Could not save WorldCore data: " + message, failure);
        boolean firstTime;
        List<Waiter> failed;
        synchronized (lock) {
            restoreLocked(inFlight);
            inFlight = null;
            backoffMillis = backoffMillis == 0
                    ? INITIAL_RETRY_MILLIS : Math.min(backoffMillis * 2, MAX_RETRY_MILLIS);
            retryAtMillis = clock.getAsLong() + backoffMillis;
            lastErrorMessage = message;
            firstTime = loggedErrors.add(key);
            failed = new ArrayList<>(waiters);
            waiters.clear();
        }
        if (firstTime) {
            logger.log(Level.SEVERE, "Failed to save WorldCore data; will retry", failure);
        }
        for (Waiter waiter : failed) {
            waiter.future().completeExceptionally(error);
        }
    }

    /**
     * Returns a failed batch to the pending changes. A row that was put or removed again since the
     * batch was taken keeps its newer value.
     */
    private void restoreLocked(Batch batch) {
        for (Map.Entry<UUID, WorldRow> entry : batch.worlds().entrySet()) {
            pendingWorlds.putIfAbsent(entry.getKey(), entry.getValue());
        }
        for (Map.Entry<UUID, Optional<RegionRow>> entry : batch.regions().entrySet()) {
            pendingRegions.putIfAbsent(entry.getKey(), entry.getValue());
        }
        for (Map.Entry<PropertyId, Optional<PropertyRow>> entry : batch.properties().entrySet()) {
            pendingProperties.putIfAbsent(entry.getKey(), entry.getValue());
        }
        for (Map.Entry<ConditionId, Optional<ConditionRow>> entry : batch.conditions().entrySet()) {
            pendingConditions.putIfAbsent(entry.getKey(), entry.getValue());
        }
        for (Map.Entry<TagRow, Boolean> entry : batch.tags().entrySet()) {
            pendingTags.putIfAbsent(entry.getKey(), entry.getValue());
        }
        pendingVillages.addAll(batch.villages());
        batch.players().forEach(row -> pendingPlayers.putIfAbsent(row.id(), row));
        // The failed rows go before the newer ones. A newer row with the same key is dropped, since the
        // first recorded event wins.
        Set<String> failedKeys = new HashSet<>();
        List<HistoryRow> reordered = new ArrayList<>(batch.history());
        for (HistoryRow row : batch.history()) {
            failedKeys.add(row.idempotencyKey());
        }
        for (HistoryRow row : pendingHistory) {
            if (!failedKeys.contains(row.idempotencyKey())) {
                reordered.add(row);
            }
        }
        pendingHistory = reordered;
    }

    private boolean flushWithinLimit(long deadline) {
        for (int attempt = 1; attempt <= 2 && !isIdle(); attempt++) {
            try {
                flush().get(remaining(deadline), TimeUnit.NANOSECONDS);
            } catch (ExecutionException e) {
                // The rows stay pending; the second attempt is the last one.
            } catch (TimeoutException e) {
                return false;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }

    private boolean awaitWriterStop(long deadline) {
        try {
            return writer.awaitTermination(remaining(deadline), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static long remaining(long deadline) {
        return Math.max(0L, deadline - System.nanoTime());
    }

    private List<String> describeUnsaved() {
        Map<UUID, WorldRow> worlds = new HashMap<>();
        Map<UUID, Optional<RegionRow>> regions = new HashMap<>();
        Map<PropertyId, Optional<PropertyRow>> properties = new HashMap<>();
        Map<ConditionId, Optional<ConditionRow>> conditions = new HashMap<>();
        Map<TagRow, Boolean> tags = new HashMap<>();
        List<HistoryRow> history = new ArrayList<>();
        Set<IgnoredVillageRow> villages = new HashSet<>();
        Map<UUID, PlayerRow> players = new HashMap<>();
        synchronized (lock) {
            if (inFlight != null) {
                villages.addAll(inFlight.villages());
                inFlight.players().forEach(row -> players.put(row.id(), row));
                worlds.putAll(inFlight.worlds());
                regions.putAll(inFlight.regions());
                properties.putAll(inFlight.properties());
                conditions.putAll(inFlight.conditions());
                tags.putAll(inFlight.tags());
                history.addAll(inFlight.history());
            }
            worlds.putAll(pendingWorlds);
            regions.putAll(pendingRegions);
            properties.putAll(pendingProperties);
            conditions.putAll(pendingConditions);
            tags.putAll(pendingTags);
            history.addAll(pendingHistory);
            villages.addAll(pendingVillages);
            players.putAll(pendingPlayers);
        }
        List<String> unsaved = new ArrayList<>();
        for (WorldRow row : worlds.values()) {
            unsaved.add("world " + row.id() + " (" + row.name() + ")");
        }
        for (Map.Entry<UUID, Optional<RegionRow>> entry : regions.entrySet()) {
            unsaved.add(entry.getValue()
                    .map(row -> "region " + row.id() + " (" + row.name() + ") in world " + row.world())
                    .orElse("region " + entry.getKey() + " (removed)"));
        }
        for (Map.Entry<PropertyId, Optional<PropertyRow>> entry : properties.entrySet()) {
            PropertyId id = entry.getKey();
            String change = entry.getValue().map(row -> "set to " + row.value()).orElse("removed");
            unsaved.add("property " + id.namespace() + ":" + id.name() + " on " + id.target()
                    + " (" + change + ")");
        }
        for (Map.Entry<ConditionId, Optional<ConditionRow>> entry : conditions.entrySet()) {
            ConditionId id = entry.getKey();
            String change = entry.getValue().map(row -> "set to " + row.value()).orElse("removed");
            unsaved.add("condition " + id.namespace() + ":" + id.name() + " on " + id.region()
                    + " (" + change + ")");
        }
        for (Map.Entry<TagRow, Boolean> entry : tags.entrySet()) {
            unsaved.add("tag " + entry.getKey().tag() + " on " + entry.getKey().region()
                    + " (" + (entry.getValue() ? "added" : "removed") + ")");
        }
        for (HistoryRow row : history) {
            unsaved.add("history event " + row.type() + " on " + row.target());
        }
        for (IgnoredVillageRow row : villages) {
            unsaved.add("deleted village at chunk " + row.chunkX() + ", " + row.chunkZ() + " in world "
                    + row.world() + " (it may be found again)");
        }
        for (PlayerRow row : players.values()) {
            unsaved.add("name of player " + row.id() + " (" + row.name() + ")");
        }
        return unsaved;
    }
}
