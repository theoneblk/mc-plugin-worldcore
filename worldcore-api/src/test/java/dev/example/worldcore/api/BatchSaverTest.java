package dev.example.worldcore.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;

class BatchSaverTest {

    /** Rows are appended, so a batch written twice would show. */
    private static final class Rows implements BatchSaver.Changes<List<String>> {
        final List<String> unsaved = new ArrayList<>();
        final List<String> stored = new ArrayList<>();
        volatile Throwable failure;
        volatile CountDownLatch started;
        volatile CountDownLatch release;

        @Override
        public List<String> take() {
            List<String> batch = List.copyOf(unsaved);
            unsaved.clear();
            return batch;
        }

        @Override
        public boolean isEmpty(List<String> batch) {
            return batch.isEmpty();
        }

        @Override
        public void putBack(List<String> batch) {
            unsaved.addAll(0, batch);
        }

        @Override
        public void write(List<String> batch) throws StorageException {
            if (started != null) {
                started.countDown();
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (failure instanceof Error e) {
                throw e;
            }
            if (failure != null) {
                throw new StorageException("disk full", failure);
            }
            stored.addAll(batch);
        }
    }

    private final Rows rows = new Rows();
    /** Work the server has not started yet. */
    private final Queue<Runnable> async = new ArrayDeque<>();
    private final Queue<Runnable> mainThread = new ArrayDeque<>();
    private final SaveQueue queue = new SaveQueue(async::add, quiet());
    private final BatchSaver<List<String>> saver =
            new BatchSaver<>(queue, mainThread::add, quiet(), "rows", rows);

    private static void runAll(Queue<Runnable> tasks) {
        while (!tasks.isEmpty()) {
            tasks.remove().run();
        }
    }

    @Test
    void takesNoBatchWhileOneIsWaiting() {
        rows.unsaved.add("a");
        saver.save();
        rows.unsaved.add("b");
        saver.save();
        assertEquals(List.of("b"), rows.unsaved);

        runAll(async);
        saver.save();
        runAll(async);
        assertEquals(List.of("a", "b"), rows.stored);
    }

    @Test
    void aFailedBatchIsSavedWithTheNextOne() {
        for (Throwable failure : List.of(new IllegalStateException("disk full"), new OutOfMemoryError("simulated"))) {
            rows.stored.clear();
            rows.failure = failure;
            rows.unsaved.add("a");
            saver.save();
            runAll(async);
            assertEquals(List.of(), rows.stored);

            rows.failure = null;
            rows.unsaved.add("b");
            saver.save();
            runAll(async);
            assertEquals(List.of("a", "b"), rows.stored);
        }
    }

    @Test
    void moreWorkFollowsTheSaveOnlyIfThatWorked() {
        List<List<String>> copies = new ArrayList<>();
        rows.unsaved.add("a");
        rows.failure = new IllegalStateException();
        CompletableFuture<Void> failed = saver.saveThen(() -> copies.add(List.copyOf(rows.stored)));
        runAll(async);
        assertTrue(failed.isCompletedExceptionally());
        assertEquals(List.of(), copies);

        rows.failure = null;
        CompletableFuture<Void> done = saver.saveThen(() -> copies.add(List.copyOf(rows.stored)));
        runAll(async);
        done.join();
        assertEquals(List.of(List.of("a")), copies);
    }

    @Test
    void moreWorkWaitsForTheBatchUnderWayAndIncludesItEvenIfItFails() {
        List<List<String>> copies = new ArrayList<>();
        rows.unsaved.add("a");
        rows.failure = new IllegalStateException();
        saver.save();
        CompletableFuture<Void> done = saver.saveThen(() -> copies.add(List.copyOf(rows.stored)));
        runAll(async);
        rows.failure = null;
        rows.unsaved.add("b");
        assertFalse(done.isDone());

        runAll(mainThread);
        runAll(async);
        done.join();
        assertEquals(List.of(List.of("a", "b")), copies);
    }

    @Test
    void finishAlsoDoesTheWorkThatFollowsASave() {
        List<List<String>> copies = new ArrayList<>();
        rows.unsaved.add("a");
        CompletableFuture<Void> done = saver.saveThen(() -> copies.add(List.copyOf(rows.stored)));
        assertTrue(saver.finish(10));
        done.join();
        assertEquals(List.of(List.of("a")), copies);
    }

    @Test
    void finishSavesWhatFailedAndWhatIsNew() {
        rows.unsaved.add("a");
        rows.failure = new IllegalStateException();
        saver.save();
        runAll(async);
        rows.failure = null;
        rows.unsaved.add("b");
        assertTrue(saver.finish(10));
        assertEquals(List.of("a", "b"), rows.stored);
    }

    @Test
    void finishTellsWhenTheLastSaveFails() {
        rows.unsaved.add("a");
        rows.failure = new IllegalStateException();
        assertFalse(saver.finish(10));
    }

    @Test
    void finishSavesABatchTheQueueNeverGotTo() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        queue.execute(() -> {
            started.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        rows.unsaved.add("a");
        saver.save();
        Thread other = new Thread(() -> runAll(async));
        other.start();
        assertTrue(started.await(10, TimeUnit.SECONDS));

        rows.unsaved.add("b");
        assertTrue(saver.finish(0));
        release.countDown();
        other.join(10_000);
        assertEquals(List.of("a", "b"), rows.stored);
    }

    @Test
    void finishWaitsForAWriteThatStartedAndDoesNotRepeatIt() throws Exception {
        rows.started = new CountDownLatch(1);
        rows.release = new CountDownLatch(1);
        rows.unsaved.add("a");
        saver.save();
        Thread other = new Thread(() -> runAll(async));
        other.start();
        assertTrue(rows.started.await(10, TimeUnit.SECONDS));

        rows.unsaved.add("b");
        Thread releaser = new Thread(() -> {
            try {
                Thread.sleep(200); // long enough for finish() to give up on the queue
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            rows.release.countDown();
        });
        releaser.start();
        assertTrue(saver.finish(0));
        other.join(10_000);
        assertEquals(List.of("a", "b"), rows.stored);
    }

    private static Logger quiet() {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        return logger;
    }
}
