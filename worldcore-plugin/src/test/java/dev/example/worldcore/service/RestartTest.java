package dev.example.worldcore.service;

import dev.example.worldcore.testing.RecordingActionBar;
import dev.example.worldcore.api.Condition;
import dev.example.worldcore.api.HistoryEvent;
import dev.example.worldcore.api.Key;
import dev.example.worldcore.api.Namespace;
import dev.example.worldcore.api.PropertyKey;
import dev.example.worldcore.api.Region;
import dev.example.worldcore.api.Stamped;
import dev.example.worldcore.api.BiomeGroup;
import dev.example.worldcore.geo.Cell;
import dev.example.worldcore.geo.Partition;
import dev.example.worldcore.storage.Batch;
import dev.example.worldcore.storage.H2Storage;
import dev.example.worldcore.storage.HistoryRow;
import dev.example.worldcore.storage.RegionRow;
import dev.example.worldcore.storage.WorldRow;
import dev.example.worldcore.storage.WriteBehind;
import dev.example.worldcore.testsupport.TestServices;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Data written by one service must read back identically after a restart from the same file. */
class RestartTest {

    private static final int REGIONS = 50;
    private static final int CELL = Partition.DEFAULT_CELL_SIZE;
    private static final Logger LOG = Logger.getLogger(RestartTest.class.getName());
    private static final PropertyKey<String> NOTE = new PropertyKey<>(new Key("restart", "note"), String.class);
    private static final PropertyKey<Double> LEVEL = new PropertyKey<>(new Key("restart", "level"), Double.class);
    private static final Key ZONE = new Key("restart", "zone");
    private static final Key FOREST = new Key("restart", "forest");
    private static final Key RAID = new Key("restart", "raid");
    private static final LoadedChunks LOADED = (loadedWorld, chunkX, chunkZ) -> true;

    @TempDir
    Path dir;

    @Test
    void stateReadsBackIdenticallyAfterARestartAndNothingIsQueued() throws Exception {
        Path path = dir.resolve("worldcore");
        UUID world = UUID.randomUUID();
        long seed = 99L;
        BiomeGroup[] groups = BiomeGroup.values();

        H2Storage storage = new H2Storage(path);
        long[] now = {1_000L};
        WriteBehind writer = new WriteBehind(storage, LOG, () -> now[0]);
        WorldCoreService first = new WorldCoreService(storage.loadAll(), writer, () -> now[0], (loaded, chunkX, chunkZ) -> true, java.util.logging.Logger.getLogger("test"),
                new RecordingActionBar(), TestServices.NO_SIDEBAR, TestServices.NO_ATTACKERS, TestServices.NO_CONTAINERS, changes -> { });
        first.registerWorld(world, "overworld", seed);
        List<Cell> cells = new ArrayList<>();
        List<Region> placed = new ArrayList<>();
        for (int i = 0; i < REGIONS; i++) {
            Cell cell = new Cell(i, i % 7);
            cells.add(cell);
            placed.add(first.materialise(world, cell, groups[i % groups.length]));
        }
        Namespace ns = first.claim(plugin("Restart"));
        now[0] = 5_000L;
        ns.setProperty(world, NOTE, "kept");
        now[0] = 6_000L;
        ns.setProperty(placed.get(0).id(), LEVEL, 2.25);
        List<Optional<Region>> lookupsBefore = new ArrayList<>();
        for (Cell cell : cells) {
            lookupsBefore.add(first.baseRegion(world, column(cell.x()), column(cell.z())));
        }
        Optional<Stamped<String>> noteBefore = first.property(world, NOTE);
        Optional<Stamped<Double>> levelBefore = first.property(placed.get(0).id(), LEVEL);
        ns.flush().get(10, TimeUnit.SECONDS);
        assertEquals(List.of(), writer.close(Duration.ofSeconds(30)));

        H2Storage reopened = new H2Storage(path);
        WriteBehind reopenedWriter = new WriteBehind(reopened, LOG, () -> now[0]);
        try {
            WorldCoreService second = new WorldCoreService(reopened.loadAll(), reopenedWriter, () -> now[0], (loaded, chunkX, chunkZ) -> true, java.util.logging.Logger.getLogger("test"),
                new RecordingActionBar(), TestServices.NO_SIDEBAR, TestServices.NO_ATTACKERS, TestServices.NO_CONTAINERS, changes -> { });
            second.registerWorld(world, "overworld", 12_345L);
            assertEquals(0, reopenedWriter.depth());

            for (Region before : placed) {
                assertEquals(Optional.of(before), second.region(before.id()));
            }
            for (int i = 0; i < REGIONS; i++) {
                Cell cell = cells.get(i);
                assertEquals(lookupsBefore.get(i), second.baseRegion(world, column(cell.x()), column(cell.z())));
            }
            assertEquals(noteBefore, second.property(world, NOTE));
            assertEquals(levelBefore, second.property(placed.get(0).id(), LEVEL));
            assertEquals(placed.size(), second.baseRegions(world).size());
            assertTrue(second.baseRegions(world).containsAll(placed));
            assertEquals(0, reopenedWriter.depth());
        } finally {
            assertEquals(List.of(), reopenedWriter.close(Duration.ofSeconds(30)));
        }
    }

    @Test
    void conditionsTagsHistoryAndRegionCreationReadBackIdenticallyAfterARestart() throws Exception {
        Path path = dir.resolve("worldcore");
        UUID world = UUID.randomUUID();
        H2Storage storage = new H2Storage(path);
        long[] now = {1_000L};
        WriteBehind writer = new WriteBehind(storage, LOG, () -> now[0]);
        WorldCoreService first = new WorldCoreService(storage.loadAll(), writer, () -> now[0], LOADED, LOG,
                new RecordingActionBar(), TestServices.NO_SIDEBAR, TestServices.NO_ATTACKERS, TestServices.NO_CONTAINERS, changes -> { });
        first.registerWorld(world, "overworld", 99L);
        Region a = first.materialise(world, new Cell(1, 1), BiomeGroup.FOREST);
        Region b = first.materialise(world, new Cell(2, 2), BiomeGroup.FOREST);
        Namespace ns = first.claim(plugin("Restart"));
        now[0] = 7_000L;
        ns.replaceConditions(ZONE, Map.of(a.id(), "high", b.id(), "low"));
        now[0] = 8_000L;
        ns.replaceConditions(ZONE, Map.of(a.id(), "high"));
        first.setTag(a.id(), FOREST, true);
        ns.record(new HistoryEvent(world, RAID, 9_000L, "raid", "raid-1"));
        ns.record(new HistoryEvent(a.id(), RAID, 9_500L, "raid at region", "raid-2"));
        List<Condition> conditionsBefore = first.conditions(a.id());
        Set<Key> tagsBefore = first.tags(a.id());
        List<HistoryEvent> worldHistoryBefore = first.history(world, 10).get(10, TimeUnit.SECONDS);
        List<HistoryEvent> regionHistoryBefore = first.history(a.id(), 10).get(10, TimeUnit.SECONDS);
        assertEquals(List.of(new Condition(ZONE, a.id(), "high", 7_000L)), conditionsBefore);
        assertEquals(Set.of(FOREST), tagsBefore);
        assertEquals(List.of(new HistoryEvent(world, RAID, 9_000L, "raid", "raid-1")), worldHistoryBefore);
        assertTrue(regionHistoryBefore.contains(new HistoryEvent(a.id(), RAID, 9_500L, "raid at region", "raid-2")));
        assertTrue(regionHistoryBefore.contains(
                new HistoryEvent(a.id(), new Key("worldcore", "region_created"), 1_000L, a.name(),
                        "region_created:" + a.id())));
        ns.flush().get(10, TimeUnit.SECONDS);
        assertEquals(List.of(), writer.close(Duration.ofSeconds(30)));

        H2Storage reopened = new H2Storage(path);
        WriteBehind reopenedWriter = new WriteBehind(reopened, LOG, () -> now[0]);
        try {
            WorldCoreService second = new WorldCoreService(reopened.loadAll(), reopenedWriter, () -> now[0], LOADED, LOG,
                new RecordingActionBar(), TestServices.NO_SIDEBAR, TestServices.NO_ATTACKERS, TestServices.NO_CONTAINERS, changes -> { });
            second.registerWorld(world, "overworld", 1L);
            assertEquals(conditionsBefore, second.conditions(a.id()));
            assertEquals(tagsBefore, second.tags(a.id()));
            assertEquals(worldHistoryBefore, second.history(world, 10).get(10, TimeUnit.SECONDS));
            assertEquals(regionHistoryBefore, second.history(a.id(), 10).get(10, TimeUnit.SECONDS));
            assertEquals(0, reopenedWriter.depth());

            Namespace again = second.claim(plugin("Restart"));
            now[0] = 50_000L;
            again.replaceConditions(ZONE, Map.of(a.id(), "high"));
            second.setTag(a.id(), FOREST, true);
            assertEquals(0, reopenedWriter.depth());
            assertEquals(List.of(new Condition(ZONE, a.id(), "high", 7_000L)), second.conditions(a.id()));
        } finally {
            assertEquals(List.of(), reopenedWriter.close(Duration.ofSeconds(30)));
        }
    }

    @Test
    void historyOfARegionMergedIntoAnotherAppearsUnderTheSurvivor() throws Exception {
        Path path = dir.resolve("merged");
        UUID world = UUID.randomUUID();
        UUID survivor = UUID.randomUUID();
        UUID merged = UUID.randomUUID();
        try (H2Storage storage = new H2Storage(path)) {
            storage.write(new Batch(
                    Map.of(world, new WorldRow(world, "overworld", 1L, CELL, true)),
                    Map.of(
                            survivor, Optional.of(new RegionRow(survivor, world, 0, 0, "Survivor",
                                    "worldcore:forest", "worldcore", 1L, null)),
                            merged, Optional.of(new RegionRow(merged, world, 1, 0, "Merged", "worldcore:forest",
                                    "worldcore", 2L, survivor))),
                    Map.of(), Map.of(), Map.of(),
                    List.of(new HistoryRow(merged, "alpha:raid", 5L, "before merge", "alpha:k1"))));
        }
        H2Storage storage = new H2Storage(path);
        WriteBehind writer = new WriteBehind(storage, LOG, () -> 10L);
        try {
            WorldCoreService service = new WorldCoreService(storage.loadAll(), writer, () -> 10L, LOADED, LOG,
                new RecordingActionBar(), TestServices.NO_SIDEBAR, TestServices.NO_ATTACKERS, TestServices.NO_CONTAINERS, changes -> { });
            HistoryEvent event = new HistoryEvent(merged, new Key("alpha", "raid"), 5L, "before merge", "k1");
            assertEquals(List.of(event), service.history(survivor, 10).get(10, TimeUnit.SECONDS));
            assertEquals(List.of(event), service.history(merged, 10).get(10, TimeUnit.SECONDS));
        } finally {
            assertEquals(List.of(), writer.close(Duration.ofSeconds(30)));
        }
    }

    /** A block column inside the cell whose site is near the cell centre. */
    private static int column(int cellCoordinate) {
        return cellCoordinate * CELL + CELL / 2;
    }

    private static Plugin plugin(String name) {
        Plugin plugin = mock(Plugin.class);
        when(plugin.getName()).thenReturn(name);
        when(plugin.isEnabled()).thenReturn(true);
        return plugin;
    }
}
