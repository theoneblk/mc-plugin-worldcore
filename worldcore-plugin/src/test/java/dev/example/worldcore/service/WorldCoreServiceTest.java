package dev.example.worldcore.service;

import dev.example.worldcore.testing.RecordingActionBar;
import dev.example.worldcore.api.Key;
import dev.example.worldcore.api.Namespace;
import dev.example.worldcore.api.PropertyKey;
import dev.example.worldcore.api.Region;
import dev.example.worldcore.api.Stamped;
import dev.example.worldcore.api.BiomeGroup;
import dev.example.worldcore.api.StorageException;
import dev.example.worldcore.geo.Cell;
import dev.example.worldcore.geo.Partition;
import dev.example.worldcore.storage.Batch;
import dev.example.worldcore.storage.RegionRow;
import dev.example.worldcore.storage.Snapshot;
import dev.example.worldcore.storage.Storage;
import dev.example.worldcore.storage.WorldRow;
import dev.example.worldcore.storage.WriteBehind;
import dev.example.worldcore.testsupport.TestServices;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldCoreServiceTest {

    private static final long SEED = 42L;
    private static final int CELL = Partition.DEFAULT_CELL_SIZE;
    private static final UUID WORLD = UUID.randomUUID();
    private static final PropertyKey<Double> LEVEL = new PropertyKey<>(new Key("alpha", "level"), Double.class);

    private long now;
    private WriteBehind writer;
    private WorldCoreService service;

    @BeforeEach
    void setUp() {
        now = 1_000L;
        service = newService(new Snapshot(List.of(), List.of(), List.of(), List.of(), List.of(), Set.of()));
    }

    @AfterEach
    void closeWriter() {
        assertEquals(List.of(), writer.close(Duration.ofSeconds(10)));
    }

    private WorldCoreService newService(Snapshot snapshot) {
        writer = new WriteBehind(new NoSaveStorage(), Logger.getLogger(WorldCoreServiceTest.class.getName()),
                () -> now);
        return new WorldCoreService(snapshot, writer, () -> now, (loaded, chunkX, chunkZ) -> true, java.util.logging.Logger.getLogger("test"),
                new RecordingActionBar(), TestServices.NO_SIDEBAR, TestServices.NO_ATTACKERS, TestServices.NO_CONTAINERS, changes -> { });
    }

    @Test
    void materialiseTwiceGivesOneRecord() {
        service.registerWorld(WORLD, "overworld", SEED);
        Cell cell = new Cell(3, -2);
        Region first = service.materialise(WORLD, cell, BiomeGroup.FOREST);
        int depth = writer.depth();
        Region second = service.materialise(WORLD, cell, BiomeGroup.FOREST);

        assertEquals(first, second);
        assertEquals(depth, writer.depth());
        assertEquals(1, service.baseRegions(WORLD).size());
        assertEquals("worldcore", first.owner());
        assertEquals(BiomeGroup.FOREST.type(), first.type());
        assertFalse(first.overlay());
        assertEquals(0, first.priority());
        assertEquals(now, first.createdAt());
        assertEquals(new Partition(SEED, CELL).bounds(cell), first.bounds());
        assertEquals(Optional.of(first), service.region(first.id()));
    }

    @Test
    void namesAreUniqueAcrossFiveHundredCellsOfOneGroup() {
        service.registerWorld(WORLD, "overworld", SEED);
        Set<String> names = new HashSet<>();
        for (int i = 0; i < 500; i++) {
            names.add(service.materialise(WORLD, new Cell(i, 0), BiomeGroup.FOREST).name().toLowerCase());
        }
        assertEquals(500, names.size());
        assertEquals(500, service.baseRegions(WORLD).size());
    }

    @Test
    void twoWorldsMayShareAName() {
        UUID other = UUID.randomUUID();
        service.registerWorld(WORLD, "Overworld", 1L);
        service.registerWorld(other, "Overworld", 2L);
        assertTrue(service.partition(WORLD).isPresent());
        assertTrue(service.partition(other).isPresent());
        service.materialise(WORLD, new Cell(0, 0), BiomeGroup.PLAINS);
        service.materialise(other, new Cell(0, 0), BiomeGroup.PLAINS);
        assertEquals(1, service.baseRegions(WORLD).size());
        assertEquals(1, service.baseRegions(other).size());
    }

    @Test
    void theStoredSeedAndCellSizeWinWhenRegisteredAgain() {
        service = newService(new Snapshot(List.of(new WorldRow(WORLD, "old", 5L, 64, true)), List.of(),
                List.of(), List.of(), List.of(), Set.of()));
        service.registerWorld(WORLD, "new", 999L);
        Partition partition = service.partition(WORLD).orElseThrow();
        assertEquals(5L, partition.seed());
        assertEquals(64, partition.cellSize());
    }

    @Test
    void newWorldUsesTheGivenSeedAndTheDefaultCellSize() {
        service.registerWorld(WORLD, "overworld", SEED);
        Partition partition = service.partition(WORLD).orElseThrow();
        assertEquals(SEED, partition.seed());
        assertEquals(CELL, partition.cellSize());
    }

    @Test
    void deactivatedWorldsGiveEmptyLookupsButRegionByIdStillWorks() {
        service.registerWorld(WORLD, "overworld", SEED);
        Region placed = service.materialise(WORLD, new Cell(1, 1), BiomeGroup.DESERT);
        int x = column(1);
        assertTrue(service.baseRegion(WORLD, x, x).isPresent());

        service.deactivateWorldsExcept(Set.of());

        assertTrue(service.partition(WORLD).isEmpty());
        assertTrue(service.baseRegion(WORLD, x, x).isEmpty());
        assertTrue(service.baseRegions(WORLD).isEmpty());
        assertEquals(Optional.of(placed), service.region(placed.id()));
        assertThrows(IllegalStateException.class,
                () -> service.materialise(WORLD, new Cell(9, 9), BiomeGroup.DESERT));

        service.registerWorld(WORLD, "overworld", SEED);
        assertTrue(service.baseRegion(WORLD, x, x).isPresent());
    }

    @Test
    void unknownWorldsAreEmptyAndCannotGetRegions() {
        UUID unknown = UUID.randomUUID();
        assertTrue(service.partition(unknown).isEmpty());
        assertTrue(service.baseRegion(unknown, 0, 0).isEmpty());
        assertTrue(service.baseRegions(unknown).isEmpty());
        assertFalse(service.hasRegion(unknown, new Cell(0, 0)));
        assertThrows(IllegalStateException.class,
                () -> service.materialise(unknown, new Cell(0, 0), BiomeGroup.FOREST));
    }

    @Test
    void mergedRowsResolveToTheSurvivorIncludingChainsLoopsAndMissingSurvivors() {
        UUID survivorId = UUID.randomUUID();
        UUID chainA = UUID.randomUUID();
        UUID chainB = UUID.randomUUID();
        UUID loopA = UUID.randomUUID();
        UUID loopB = UUID.randomUUID();
        UUID orphan = UUID.randomUUID();
        Snapshot snapshot = new Snapshot(
                List.of(new WorldRow(WORLD, "overworld", SEED, CELL, true)),
                List.of(
                        new RegionRow(survivorId, WORLD, 0, 0, "Survivor", "worldcore:forest", "worldcore",
                                1L, null),
                        new RegionRow(chainA, WORLD, 1, 0, "Chain A", "worldcore:forest", "worldcore", 2L, chainB),
                        new RegionRow(chainB, WORLD, 2, 0, "Chain B", "worldcore:forest", "worldcore", 3L,
                                survivorId),
                        new RegionRow(loopA, WORLD, 5, 5, "Loop A", "worldcore:forest", "worldcore", 4L, loopB),
                        new RegionRow(loopB, WORLD, 6, 5, "Loop B", "worldcore:forest", "worldcore", 5L, loopA),
                        new RegionRow(orphan, WORLD, 7, 7, "Orphan", "worldcore:forest", "worldcore", 6L,
                                UUID.randomUUID())),
                List.of(), List.of(), List.of(), Set.of());
        service = newService(snapshot);

        Region survivor = service.region(survivorId).orElseThrow();
        assertEquals("Survivor", survivor.name());
        assertEquals(Optional.of(survivor), service.region(chainA));
        assertEquals(Optional.of(survivor), service.region(chainB));
        assertEquals(Optional.of(survivor), service.baseRegion(WORLD, column(1), column(0)));
        assertEquals(Optional.of(survivor), service.baseRegion(WORLD, column(2), column(0)));
        assertEquals(List.of(survivor), List.copyOf(service.baseRegions(WORLD)));

        assertTrue(service.region(loopA).isEmpty());
        assertTrue(service.region(loopB).isEmpty());
        assertTrue(service.region(orphan).isEmpty());
        assertTrue(service.hasRegion(WORLD, new Cell(5, 5)));
        assertTrue(service.baseRegion(WORLD, column(5), column(5)).isEmpty());
        assertTrue(service.baseRegion(WORLD, column(7), column(7)).isEmpty());
    }

    @Test
    void propertiesOfAMergedRegionBelongToTheSurvivor() {
        UUID survivor = UUID.randomUUID();
        UUID merged = UUID.randomUUID();
        service = newService(new Snapshot(
                List.of(new WorldRow(WORLD, "overworld", SEED, CELL, true)),
                List.of(
                        new RegionRow(survivor, WORLD, 0, 0, "Survivor", "worldcore:forest", "worldcore", 1L, null),
                        new RegionRow(merged, WORLD, 1, 0, "Merged", "worldcore:forest", "worldcore", 2L, survivor)),
                List.of(), List.of(), List.of(), Set.of()));
        Namespace ns = service.claim(WorldCoreContract.plugin("Alpha", true));

        ns.setProperty(merged, LEVEL, 1.5);
        assertEquals(Optional.of(new Stamped<>(1.5, now)), service.property(survivor, LEVEL));
        assertEquals(service.property(survivor, LEVEL), service.property(merged, LEVEL));
        assertEquals(service.properties(survivor), service.properties(merged));

        ns.clearProperty(merged, LEVEL);
        assertTrue(service.property(survivor, LEVEL).isEmpty());
    }

    @Test
    void anEqualPropertyValueAndAnUnchangedWorldRegistrationQueueNothing() {
        service.registerWorld(WORLD, "overworld", SEED);
        int afterWorld = writer.depth();
        service.registerWorld(WORLD, "overworld", SEED);
        assertEquals(afterWorld, writer.depth());

        Namespace ns = service.claim(WorldCoreContract.plugin("Alpha", true));
        ns.setProperty(WORLD, LEVEL, 1.5);
        int afterSet = writer.depth();
        assertEquals(afterWorld + 1, afterSet);

        now = 5_000L;
        ns.setProperty(WORLD, LEVEL, 1.5);
        assertEquals(afterSet, writer.depth());
        assertEquals(Optional.of(new Stamped<>(1.5, 1_000L)), service.property(WORLD, LEVEL));

        ns.clearProperty(WORLD, new PropertyKey<>(new Key("alpha", "missing"), Double.class));
        assertEquals(afterSet, writer.depth());
    }

    @Test
    void propertiesCopyIsSortedByKeyText() {
        Namespace ns = service.claim(WorldCoreContract.plugin("Alpha", true));
        ns.setProperty(WORLD, new PropertyKey<>(new Key("alpha", "zeta"), Double.class), 1.0);
        ns.setProperty(WORLD, new PropertyKey<>(new Key("alpha", "beta"), Double.class), 2.0);
        assertEquals(List.of("alpha:beta", "alpha:zeta"),
                List.copyOf(service.properties(WORLD).keySet().stream().map(Key::toString).toList()));
    }

    @Test
    void setTagQueuesOnlyWhenTheTagChanges() {
        Key tag = new Key("alpha", "forest");
        int before = writer.depth();
        service.setTag(WORLD, tag, true);
        assertEquals(before + 1, writer.depth());
        service.setTag(WORLD, tag, true);
        assertEquals(before + 1, writer.depth());
        service.setTag(WORLD, tag, false);
        assertEquals(before + 1, writer.depth());
        service.setTag(WORLD, tag, false);
        assertEquals(before + 1, writer.depth());
        assertTrue(service.tags(WORLD).isEmpty());
    }

    @Test
    void aQueryAsksTheChunkLoaderForTheChunkOfTheBlock() {
        List<String> asked = new java.util.ArrayList<>();
        WorldCoreService checked = new WorldCoreService(
                new Snapshot(List.of(), List.of(), List.of(), List.of(), List.of(), Set.of()), writer, () -> now,
                (w, chunkX, chunkZ) -> {
                    asked.add(chunkX + "," + chunkZ);
                    return true;
                }, Logger.getAnonymousLogger(),
                new RecordingActionBar(), TestServices.NO_SIDEBAR, TestServices.NO_ATTACKERS, TestServices.NO_CONTAINERS, changes -> { });
        Key danger = new Key("alpha", "danger");
        Namespace ns = checked.claim(WorldCoreContract.plugin("Alpha", true));
        ns.registerQuery(danger, (w, x, y, z) -> java.util.OptionalDouble.of(1));
        assertEquals(java.util.OptionalDouble.of(1), checked.query(danger, WORLD, -1, 64, 17));
        assertEquals(List.of("-1,1"), asked);
    }

    @Test
    void aFailingQueryIsLoggedOncePerKey() {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        List<LogRecord> records = new java.util.concurrent.CopyOnWriteArrayList<>();
        logger.addHandler(new Handler() {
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
        });
        WorldCoreService checked = new WorldCoreService(
                new Snapshot(List.of(), List.of(), List.of(), List.of(), List.of(), Set.of()), writer, () -> now,
                (w, chunkX, chunkZ) -> true, logger,
                new RecordingActionBar(), TestServices.NO_SIDEBAR, TestServices.NO_ATTACKERS, TestServices.NO_CONTAINERS, changes -> { });
        Key broken = new Key("alpha", "broken");
        Namespace ns = checked.claim(WorldCoreContract.plugin("Alpha", true));
        ns.registerQuery(broken, (w, x, y, z) -> java.util.OptionalDouble.of(Double.NaN));
        assertTrue(checked.query(broken, WORLD, 0, 0, 0).isEmpty());
        assertTrue(checked.query(broken, WORLD, 1, 0, 0).isEmpty());
        assertEquals(1, records.size());
        assertEquals(Level.WARNING, records.get(0).getLevel());
    }

    /** A block column inside the cell whose site is near the cell centre. */
    private static int column(int cellCoordinate) {
        return cellCoordinate * CELL + CELL / 2;
    }

    /** Accepts every batch and keeps nothing. Writes happen only when a test calls flush or close. */
    private static final class NoSaveStorage implements Storage {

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
