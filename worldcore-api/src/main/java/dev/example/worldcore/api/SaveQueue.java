package dev.example.worldcore.api;

import java.util.ArrayDeque;
import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.plugin.Plugin;

/**
 * Runs a plugin's database work off the main thread with the server's async tasks, one piece at a time and
 * in the order it was submitted, so an older save can't overwrite a newer one.
 *
 * <p>The server starts no async tasks for a plugin that is being disabled. Call {@link #finish} in
 * {@code onDisable}: it runs what has not started yet.
 *
 * <p>The queue does not know what was saved. Work that must not be lost has to handle its own failures and
 * keep what it could not save; anything it throws is only logged.
 */
public final class SaveQueue implements Executor {

    /** Work that uses the database. */
    @FunctionalInterface
    public interface Work {
        void run() throws StorageException;
    }

    private final Executor async;
    private final Logger logger;
    /** Held while work is taken and run, so that only one piece runs at a time. */
    private final ReentrantLock running = new ReentrantLock();
    /** Guards itself and the two fields below. */
    private final Queue<Runnable> waiting = new ArrayDeque<>();
    private boolean scheduled;
    private boolean finished;

    /** @param plugin the plugin whose async tasks do the work */
    public SaveQueue(Plugin plugin) {
        this(task -> plugin.getServer().getAsyncScheduler().runNow(plugin, ignored -> task.run()),
                plugin.getLogger());
    }

    /** @param async starts the work; for tests, which have no server */
    public SaveQueue(Executor async, Logger logger) {
        this.async = Objects.requireNonNull(async, "async");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    /**
     * Runs work after everything submitted before it. Safe from any thread.
     *
     * @throws RejectedExecutionException after {@link #finish}; the work will not run
     */
    @Override
    public void execute(Runnable work) {
        Objects.requireNonNull(work, "work");
        synchronized (waiting) {
            if (finished) {
                throw new RejectedExecutionException("The save queue is finished");
            }
            waiting.add(work);
            if (scheduled) {
                return;
            }
            scheduled = true;
        }
        try {
            async.execute(this::runWaiting);
        } catch (RuntimeException e) {
            // The plugin is being disabled. The work stays queued for finish().
            synchronized (waiting) {
                scheduled = false;
            }
        }
    }

    /**
     * Runs work in its turn, and tells how it went instead of logging a failure.
     *
     * @return a future that fails with what the work threw, or if the queue is finished
     */
    public CompletableFuture<Void> submit(Work work) {
        Objects.requireNonNull(work, "work");
        CompletableFuture<Void> done = new CompletableFuture<>();
        try {
            execute(() -> {
                try {
                    work.run();
                    done.complete(null);
                } catch (StorageException | RuntimeException | Error e) {
                    done.completeExceptionally(e);
                }
            });
        } catch (RejectedExecutionException e) {
            done.completeExceptionally(e);
        }
        return done;
    }

    /**
     * Takes no more work, waits for what is running and runs the rest on this thread. Call it before the
     * last save and before closing the database.
     *
     * @return whether everything finished in time; if not, what had not started is dropped
     */
    public boolean finish(long timeoutSeconds) {
        synchronized (waiting) {
            finished = true;
        }
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        try {
            while (running.tryLock(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)) {
                try {
                    if (!runNext()) {
                        return true;
                    }
                } finally {
                    running.unlock();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        synchronized (waiting) {
            waiting.clear();
        }
        return false;
    }

    private void runWaiting() {
        boolean more = true;
        while (more) {
            running.lock();
            try {
                more = runNext();
            } finally {
                running.unlock();
            }
        }
    }

    /** Only while holding {@link #running}. @return false if nothing was waiting */
    private boolean runNext() {
        Runnable work;
        synchronized (waiting) {
            work = waiting.poll();
            if (work == null) {
                scheduled = false;
                return false;
            }
        }
        try {
            work.run();
        } catch (RuntimeException | Error e) {
            logger.log(Level.SEVERE, "Unexpected error while using the database", e);
        }
        return true;
    }
}
