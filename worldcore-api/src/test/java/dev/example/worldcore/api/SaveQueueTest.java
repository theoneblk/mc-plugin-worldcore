package dev.example.worldcore.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class SaveQueueTest {

    /** Several threads, like the server's. */
    private final ExecutorService async = Executors.newFixedThreadPool(4);
    private final List<Integer> done = Collections.synchronizedList(new ArrayList<>());

    @AfterEach
    void stop() {
        async.shutdownNow();
    }

    @Test
    void runsOneAtATimeInOrderEvenAfterFailures() {
        SaveQueue queue = new SaveQueue(async, quiet());
        AtomicInteger running = new AtomicInteger();
        AtomicInteger most = new AtomicInteger();
        queue.execute(() -> {
            throw new IllegalStateException("broken");
        });
        queue.execute(() -> {
            throw new AssertionError("broken too");
        });
        IntStream.range(0, 1000).forEach(i -> queue.execute(() -> {
            most.accumulateAndGet(running.incrementAndGet(), Math::max);
            done.add(i);
            running.decrementAndGet();
        }));

        assertTrue(queue.finish(10));
        assertEquals(IntStream.range(0, 1000).boxed().toList(), done);
        assertEquals(1, most.get());
    }

    @Test
    void worksAgainAfterBeingIdle() throws Exception {
        SaveQueue queue = new SaveQueue(async, quiet());
        for (int i = 0; i < 100; i++) {
            CountDownLatch ran = new CountDownLatch(1);
            queue.execute(ran::countDown);
            assertTrue(ran.await(10, TimeUnit.SECONDS));
        }
    }

    @Test
    void finishRunsWhatTheServerNeverStarted() {
        List<Runnable> neverStarted = new ArrayList<>();
        SaveQueue queue = new SaveQueue(neverStarted::add, quiet());
        queue.execute(() -> done.add(1));
        queue.execute(() -> done.add(2));
        assertEquals(List.of(), done);

        assertTrue(queue.finish(10));
        neverStarted.forEach(Runnable::run);
        assertEquals(List.of(1, 2), done);
    }

    @Test
    void finishRunsWhatTheServerRefused() {
        SaveQueue queue = new SaveQueue(task -> {
            throw new IllegalStateException("plugin is disabled");
        }, quiet());
        queue.execute(() -> done.add(1));
        assertTrue(queue.finish(10));
        assertEquals(List.of(1), done);
    }

    @Test
    void refusesWorkOnceFinished() {
        SaveQueue queue = new SaveQueue(async, quiet());
        assertTrue(queue.finish(10));
        assertThrows(RejectedExecutionException.class, () -> queue.execute(() -> done.add(1)));
        assertTrue(queue.finish(10));
        assertEquals(List.of(), done);
    }

    @Test
    void dropsWhatHasNotStartedWhenTimeRunsOut() throws Exception {
        SaveQueue queue = new SaveQueue(async, quiet());
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        queue.execute(() -> {
            started.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            done.add(1);
        });
        queue.execute(() -> done.add(2));
        assertTrue(started.await(10, TimeUnit.SECONDS));

        assertFalse(queue.finish(0));
        release.countDown();
        assertTrue(queue.finish(10));
        assertEquals(List.of(1), done);
    }

    @Test
    void submitTellsHowTheWorkWent() {
        SaveQueue queue = new SaveQueue(async, quiet());
        queue.submit(() -> done.add(1)).join();
        StorageException broken = new StorageException("disk full");
        CompletionException e = assertThrows(CompletionException.class, () -> queue.submit(() -> {
            throw broken;
        }).join());
        assertSame(broken, e.getCause());

        assertTrue(queue.finish(10));
        assertTrue(queue.submit(() -> done.add(2)).isCompletedExceptionally());
        assertEquals(List.of(1), done);
    }

    private static Logger quiet() {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        return logger;
    }
}
