package dev.example.worldcore.api;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.plugin.Plugin;

/**
 * Saves what changed since the last save, one batch at a time, without losing a batch whose save fails.
 *
 * <p>A batch is taken on the main thread and written on a {@link SaveQueue}. If the write fails, the batch is
 * put back before the next one is taken. No batch is taken while another is being written: if that one failed,
 * putting it back could overwrite newer changes that were already saved.
 *
 * <p>Call every method on the main thread.
 *
 * @param <B> everything that changed since the last batch; must not change once taken
 */
public final class BatchSaver<B> {

    /** The unsaved changes of a plugin, and where they are stored. */
    public interface Changes<B> {

        /** Takes everything that changed since the last call. Called on the main thread. */
        B take();

        /** @return whether there is nothing in the batch to write */
        boolean isEmpty(B batch);

        /** Marks what is in a batch as changed again, because it was not saved. Called on the main thread. */
        void putBack(B batch);

        /** Stores a batch, completely or not at all. Called on another thread, except by {@link #finish}. */
        void write(B batch) throws StorageException;
    }

    /** @param saved completes when the batch is stored, and fails if it was not */
    private record Attempt<B>(B batch, CompletableFuture<Void> saved) {
    }

    private final SaveQueue queue;
    private final Executor mainThread;
    private final Logger logger;
    private final String what;
    private final Changes<B> changes;
    /** Held while a batch is written, so that {@link #finish} knows whether one was stored. */
    private final Object writing = new Object();
    /** The last batch taken; null once it needs no more attention. */
    private Attempt<B> last;

    /**
     * @param queue where batches are written; the plugin may use it for other work too
     * @param what what is saved, for the log, such as "reputation changes"
     */
    public BatchSaver(Plugin plugin, SaveQueue queue, String what, Changes<B> changes) {
        this(queue, task -> plugin.getServer().getScheduler().runTask(plugin, task), plugin.getLogger(), what,
                changes);
    }

    /** @param mainThread runs tasks on the main thread, later; for tests, which have no server */
    public BatchSaver(SaveQueue queue, Executor mainThread, Logger logger, String what, Changes<B> changes) {
        this.queue = Objects.requireNonNull(queue, "queue");
        this.mainThread = Objects.requireNonNull(mainThread, "mainThread");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.what = Objects.requireNonNull(what, "what");
        this.changes = Objects.requireNonNull(changes, "changes");
    }

    /** Saves what changed. Does nothing while a batch is being written; the next call saves what it left. */
    public void save() {
        if (!isWriting()) {
            submitUnsaved();
        }
    }

    /**
     * Saves every change made so far, then does more work on the queue, such as
     * {@link Database#backUpTo}. Waits first if a batch is being written.
     *
     * @return a future that fails, without doing the work, if the changes could not be saved
     */
    public CompletableFuture<Void> saveThen(SaveQueue.Work work) {
        Objects.requireNonNull(work, "work");
        if (isWriting()) {
            return last.saved().handle((ignored, failure) -> null)
                    .thenComposeAsync(ignored -> saveThen(work), mainThread);
        }
        CompletableFuture<Void> saved = submitUnsaved();
        // Queued now rather than when the save is done, so that finish() still does it.
        return queue.submit(() -> {
            saved.join(); // done by now, as the queue keeps order; throws if it failed
            work.run();
        });
    }

    /**
     * Finishes the queue, then saves everything that is not saved yet on this thread, including a batch that the
     * queue did not get to. Call it in {@code onDisable}, before closing the database.
     *
     * @param timeoutSeconds how long to wait for the queue; a write that has started is always waited for
     * @return whether everything is saved; if not, the reason is logged
     */
    public boolean finish(long timeoutSeconds) {
        if (!queue.finish(timeoutSeconds)) {
            logger.warning("The database is still busy; saving the last " + what + " may take a while.");
        }
        synchronized (writing) {
            if (last != null) {
                last.saved().cancel(false); // no effect if it was written; otherwise it never will be
            }
            B batch = takeUnsaved();
            if (changes.isEmpty(batch)) {
                return true;
            }
            try {
                changes.write(batch);
                return true;
            } catch (StorageException | RuntimeException e) {
                logger.log(Level.SEVERE, "The final save failed; recent " + what + " were lost", e);
                return false;
            }
        }
    }

    private boolean isWriting() {
        return last != null && !last.saved().isDone();
    }

    /** Only while no batch is being written. */
    private B takeUnsaved() {
        if (last != null && last.saved().isCompletedExceptionally()) {
            changes.putBack(last.batch());
        }
        last = null;
        return changes.take();
    }

    /** Only while no batch is being written. */
    private CompletableFuture<Void> submitUnsaved() {
        B batch = takeUnsaved();
        if (changes.isEmpty(batch)) {
            return CompletableFuture.completedFuture(null);
        }
        Attempt<B> attempt = new Attempt<>(batch, new CompletableFuture<>());
        last = attempt;
        try {
            queue.execute(() -> write(attempt));
        } catch (RejectedExecutionException e) {
            attempt.saved().completeExceptionally(e);
        }
        return attempt.saved();
    }

    private void write(Attempt<B> attempt) {
        synchronized (writing) {
            if (attempt.saved().isDone()) {
                return; // finish() stopped waiting and saved it, so this would restore an older state
            }
            try {
                changes.write(attempt.batch());
                attempt.saved().complete(null);
            } catch (StorageException | RuntimeException | Error e) {
                // Errors too, such as running out of memory: the batch must not be lost.
                logger.log(Level.SEVERE, "Could not save recent " + what + "; will try again", e);
                attempt.saved().completeExceptionally(e);
            }
        }
    }
}
