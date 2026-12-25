package dev.example.worldcore.storage;

import dev.example.worldcore.api.StorageException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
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
    private PendingChanges pending = new PendingChanges();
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
            pending.worlds.put(row.id(), row);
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
            pending.regions.put(row.id(), Optional.of(row));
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
            pending.regions.put(id, Optional.empty());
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
            pending.properties.put(row.id(), Optional.of(row));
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
            pending.properties.put(id, Optional.empty());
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
            pending.conditions.put(row.id(), Optional.of(row));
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
            pending.conditions.put(id, Optional.empty());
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
            pending.tags.put(row, true);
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
            pending.tags.put(row, false);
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
            pending.villages.add(row);
            changeSeq++;
        }
    }

    /**
     * Queues a block that a player placed.
     *
     * @throws IllegalStateException if the queue is closed
     */
    public void put(PlacedBlockRow row) {
        queue(row, true);
    }

    /**
     * Queues the removal of a block that a player placed.
     *
     * @throws IllegalStateException if the queue is closed
     */
    public void remove(PlacedBlockRow row) {
        queue(row, false);
    }

    private void queue(PlacedBlockRow row, boolean present) {
        Objects.requireNonNull(row, "row");
        synchronized (lock) {
            requireOpen();
            pending.placedBlocks.put(row, present);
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
            pending.players.put(row.id(), row);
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
            pending.history.add(row);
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
            if (closed || inFlight != null || pending.isEmpty()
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
            if (inFlight == null && pending.isEmpty()) {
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
            return pending.size() + (inFlight == null ? 0 : inFlight.size());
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

    private boolean isIdle() {
        synchronized (lock) {
            return inFlight == null && pending.isEmpty();
        }
    }

    /** Moves the pending changes into a new in-flight batch. Call only while holding lock. */
    private Batch takePendingLocked() {
        Batch batch = pending.toBatch();
        pending = new PendingChanges();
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
                if (!pending.isEmpty()) {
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
            pending.putBack(inFlight);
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
        PendingChanges unsaved = new PendingChanges();
        synchronized (lock) {
            unsaved.putBack(pending.toBatch());
            if (inFlight != null) {
                unsaved.putBack(inFlight);
            }
        }
        return unsaved.describe();
    }
}
