package dev.example.worldcore.service;

import dev.example.worldcore.testing.RecordingActionBar;
import dev.example.worldcore.api.Region;
import dev.example.worldcore.api.BiomeGroup;
import dev.example.worldcore.api.StorageException;
import dev.example.worldcore.geo.Cell;
import dev.example.worldcore.geo.Partition;
import dev.example.worldcore.storage.Batch;
import dev.example.worldcore.storage.Snapshot;
import dev.example.worldcore.storage.Storage;
import dev.example.worldcore.storage.WriteBehind;
import dev.example.worldcore.testsupport.TestServices;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Measures base region lookups on 5,000 regions in one world. Run it with the {@code lookupBenchmark}
 * Gradle task. It is a plain {@code main}, not a test, so the test task never runs it.
 */
public final class LookupBenchmark {

    private static final int COLUMNS = 100;
    private static final int ROWS = 50;
    private static final long SEED = 20_260_101L;
    private static final int BATCH = 1_000_000;
    private static final int WARM_UP_LOOKUPS = 2_000_000;
    private static final int LOOKUPS = 10_000_000;

    private LookupBenchmark() {
    }

    /**
     * Creates the regions, warms up the JIT, then times the lookups.
     *
     * @param args not used
     */
    public static void main(String[] args) {
        UUID world = UUID.randomUUID();
        WriteBehind writer = new WriteBehind(new DiscardStorage(),
                Logger.getLogger(LookupBenchmark.class.getName()), System::currentTimeMillis);
        WorldCoreService service = new WorldCoreService(new Snapshot(List.of(), List.of(), List.of(), List.of(), List.of(), Set.of()),
                writer, System::currentTimeMillis, (loaded, chunkX, chunkZ) -> true, java.util.logging.Logger.getLogger("test"),
                new RecordingActionBar(), TestServices.NO_SIDEBAR, TestServices.NO_ATTACKERS, TestServices.NO_CONTAINERS, changes -> { });
        service.registerWorld(world, "benchmark", SEED);
        int cellSize = service.partition(world).map(Partition::cellSize).orElseThrow();
        for (int x = 0; x < COLUMNS; x++) {
            for (int z = 0; z < ROWS; z++) {
                service.materialise(world, new Cell(x, z), BiomeGroup.FOREST);
            }
        }
        int regions = service.baseRegions(world).size();
        int spanX = COLUMNS * cellSize;
        int spanZ = ROWS * cellSize;

        Random random = new Random(SEED);
        int[] xs = new int[BATCH];
        int[] zs = new int[BATCH];
        long found = 0;
        for (int done = 0; done < WARM_UP_LOOKUPS; done += BATCH) {
            fill(random, spanX, spanZ, xs, zs);
            found += lookupAll(service, world, xs, zs);
        }

        long nanos = 0;
        for (int done = 0; done < LOOKUPS; done += BATCH) {
            fill(random, spanX, spanZ, xs, zs);
            long start = System.nanoTime();
            found += lookupAll(service, world, xs, zs);
            nanos += System.nanoTime() - start;
        }

        double seconds = nanos / 1_000_000_000.0;
        System.out.printf("regions=%d lookups=%d time=%.3f s rate=%,d lookups/s found=%d%n",
                regions, LOOKUPS, seconds, Math.round(LOOKUPS / seconds), found);
        writer.close(Duration.ofSeconds(10));
    }

    /** Fills the arrays with seeded random block columns inside the covered area. */
    private static void fill(Random random, int spanX, int spanZ, int[] xs, int[] zs) {
        for (int i = 0; i < xs.length; i++) {
            xs[i] = random.nextInt(spanX);
            zs[i] = random.nextInt(spanZ);
        }
    }

    /** Looks up every column and returns how many had a region. The count keeps the calls alive. */
    private static long lookupAll(WorldCoreService service, UUID world, int[] xs, int[] zs) {
        long found = 0;
        for (int i = 0; i < xs.length; i++) {
            Optional<Region> region = service.baseRegion(world, xs[i], zs[i]);
            if (region.isPresent()) {
                found++;
            }
        }
        return found;
    }

    /** Storage that keeps nothing. The benchmark measures lookups, not saving. */
    private static final class DiscardStorage implements Storage {

        @Override
        public Snapshot loadAll() {
            return new Snapshot(List.of(), List.of(), List.of(), List.of(), List.of(), Set.of());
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
        public void write(Batch batch) {
        }

        @Override
        public List<dev.example.worldcore.storage.HistoryRow> history(
                java.util.Collection<java.util.UUID> targets, int limit) {
            return List.of();
        }

        @Override
        public void close() {
        }
    }
}
