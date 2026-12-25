package dev.example.worldcore.service;

import dev.example.worldcore.api.Box;
import dev.example.worldcore.api.Namespace;
import dev.example.worldcore.api.PropertyKey;
import dev.example.worldcore.api.HistoryEvent;
import dev.example.worldcore.api.Key;
import dev.example.worldcore.api.Region;
import dev.example.worldcore.api.WorldCore;
import dev.example.worldcore.api.BiomeGroup;
import dev.example.worldcore.geo.Cell;
import dev.example.worldcore.geo.Partition;
import dev.example.worldcore.storage.H2Storage;
import dev.example.worldcore.storage.WriteBehind;
import dev.example.worldcore.testsupport.TestServices;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Administrator region edits: rename, retype, tag and merge, with the data and history rules and a restart. */
class RegionEditTest {

    private static final long SEED = 7_331L;
    private static final int CELL = Partition.DEFAULT_CELL_SIZE;
    private static final Logger LOG = Logger.getLogger(RegionEditTest.class.getName());
    private static final Key TAG_WILD = Key.parse("worldcore:wild");
    private static final Key TAG_SAFE = Key.parse("worldcore:safe");
    private static final Key NOTE = Key.parse("alpha:note");
    private static final PropertyKey<String> NOTE_KEY = new PropertyKey<>(NOTE, String.class);

    @TempDir
    Path dir;

    private final Partition partition = new Partition(SEED, CELL);
    private final UUID world = UUID.randomUUID();
    private H2Storage storage;
    private WriteBehind writer;
    private WorldCoreService service;

    @BeforeEach
    void open() throws Exception {
        storage = new H2Storage(dir.resolve("worldcore"));
        writer = new WriteBehind(storage, LOG, () -> 1_000L);
        service = TestServices.service(storage.loadAll(), writer);
        service.registerWorld(world, "overworld", SEED);
    }

    /** Saves everything, closes the database and opens it again, as a restart does. */
    private void restart() throws Exception {
        service.save().get(10, TimeUnit.SECONDS);
        storage.close();
        storage = new H2Storage(dir.resolve("worldcore"));
        writer = new WriteBehind(storage, LOG, () -> 1_000L);
        service = TestServices.service(storage.loadAll(), writer);
    }

    /** Cells found around the origin cell: two that touch it, and one whose box overlaps but does not touch. */
    private record Pair(Cell touching, Cell apart, Cell touchingAgain) {
    }

    /** The pair is the same for every test, since every test uses the same seed, so it is found once. */
    private static Pair pair;

    private Pair findPair() {
        if (pair != null) {
            return pair;
        }
        Cell origin = partition.cellAt(0, 0);
        List<Cell> touching = new ArrayList<>();
        Cell apart = null;
        List<int[]> spots = new ArrayList<>();
        for (int x = -1024; x <= 1024; x += 128) {
            for (int z = -1024; z <= 1024; z += 128) {
                spots.add(new int[] {x, z});
            }
        }
        spots.sort(java.util.Comparator.comparingLong(spot -> (long) spot[0] * spot[0] + (long) spot[1] * spot[1]));
        for (int[] spot : spots) {
            if (touching.size() == 2 && apart != null) {
                break;
            }
            Cell other = partition.cellAt(spot[0], spot[1]);
            if (other.equals(origin) || touching.contains(other)
                    || !overlap(partition.bounds(origin), partition.bounds(other))) {
                continue;
            }
            if (bruteTouch(origin, other)) {
                if (touching.size() < 2) {
                    touching.add(other);
                }
            } else if (apart == null) {
                apart = other;
            }
        }
        assertTrue(touching.size() == 2 && apart != null, "the test needs two touching cells and one separate cell");
        pair = new Pair(touching.get(0), apart, touching.get(1));
        return pair;
    }

    /**
     * An independent check: looks at every pair of neighbouring columns where one column is in each cell. Both
     * columns of such a pair lie in the shared area of the two boxes, so only that area is looked at.
     */
    private boolean bruteTouch(Cell a, Cell b) {
        Box ba = partition.bounds(a);
        Box bb = partition.bounds(b);
        int minX = Math.max(ba.minX(), bb.minX());
        int maxX = Math.min(ba.maxX(), bb.maxX());
        int minZ = Math.max(ba.minZ(), bb.minZ());
        int maxZ = Math.min(ba.maxZ(), bb.maxZ());
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                Cell here = partition.cellAt(x, z);
                if (isPair(here, partition.cellAt(x + 1, z), a, b) || isPair(here, partition.cellAt(x, z + 1), a, b)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isPair(Cell one, Cell two, Cell a, Cell b) {
        return (one.equals(a) && two.equals(b)) || (one.equals(b) && two.equals(a));
    }

    private static boolean overlap(Box a, Box b) {
        return a.minX() <= b.maxX() && b.minX() <= a.maxX() && a.minZ() <= b.maxZ() && b.minZ() <= a.maxZ();
    }

    private Region base(Cell cell, String name) {
        Region region = service.materialise(world, cell, BiomeGroup.FOREST);
        service.renameBase(region.id(), name);
        return service.region(region.id()).orElseThrow();
    }

    private static String message(Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
        throw new AssertionError("expected a refusal");
    }

    @Test
    void renameKeepsBaseNamesUniqueIgnoringCase() throws Exception {
        Pair pair = findPair();
        Region first = base(partition.cellAt(0, 0), "Camp");
        Region second = base(pair.touching(), "Hill");
        assertEquals("Camp", service.region(first.id()).orElseThrow().name());

        assertTrue(message(() -> service.renameBase(second.id(), "camp")).contains("already named"));
        assertTrue(message(() -> service.renameBase(second.id(), "  ")).contains("1 to 255"));
        assertTrue(message(() -> service.renameBase(second.id(), "x".repeat(256))).contains("1 to 255"));

        service.renameBase(first.id(), "CAMP");
        assertEquals("CAMP", service.region(first.id()).orElseThrow().name());
        assertEquals(List.of("CAMP", "Hill"), service.baseRegions(world).stream().map(Region::name).toList());
    }

    @Test
    void retypeChangesABaseRegionAndRefusesAnOverlay() {
        Region base = base(partition.cellAt(0, 0), "Lake");
        Key type = Key.parse("worldcore:lake");
        assertEquals(type, service.retypeBase(base.id(), type).type());

        Region overlay = service.saveOverlay(null, world, "Camp", WorldCore.SETTLEMENT,
                new Box(0, -64, 0, 9, 319, 9), Region.OWNER_WORLDCORE, 0);
        assertTrue(message(() -> service.retypeBase(overlay.id(), type)).contains("overlay"));
    }

    @Test
    void tagReportsWhetherAnythingChanged() {
        Region base = base(partition.cellAt(0, 0), "Lake");
        assertTrue(service.setTag(base.id(), TAG_WILD, true));
        assertFalse(service.setTag(base.id(), TAG_WILD, true));
        assertTrue(service.setTag(base.id(), TAG_WILD, false));
        assertFalse(service.setTag(base.id(), TAG_WILD, false));
    }

    @Test
    void mergeTouchingRegionsUnitesTagsAndKeepsSurvivorData() throws Exception {
        Pair pair = findPair();
        Region survivor = base(partition.cellAt(0, 0), "Keep");
        Region merged = base(pair.touching(), "Drop");
        service.setTag(survivor.id(), TAG_WILD, true);
        service.setTag(merged.id(), TAG_SAFE, true);
        Namespace alpha = alpha();
        alpha.setProperty(survivor.id(), NOTE_KEY, "mine");
        alpha.setProperty(merged.id(), NOTE_KEY, "theirs");

        service.mergeBase(survivor.id(), merged.id());

        assertEquals(survivor.id(), service.region(merged.id()).orElseThrow().id());
        assertEquals(List.of("Keep"), service.baseRegions(world).stream().map(Region::name).toList());
        assertEquals(Set.of(TAG_WILD, TAG_SAFE), service.tags(survivor.id()));
        assertEquals("mine", service.property(survivor.id(), NOTE_KEY).orElseThrow().value());
        assertEquals(survivor.id(), service.baseRegion(world, column(partition.cellAt(0, 0).x()),
                column(partition.cellAt(0, 0).z())).orElseThrow().id());
        assertEquals(survivor.id(), service.baseRegion(world, column(pair.touching().x()),
                column(pair.touching().z())).orElseThrow().id());
        Box union = service.region(survivor.id()).orElseThrow().bounds();
        assertTrue(union.minX() <= partition.bounds(pair.touching()).minX());
        assertTrue(union.maxX() >= partition.bounds(pair.touching()).maxX());
    }

    @Test
    void touchingIsDecidedFromTheColumnsNotTheBoxes() {
        Pair pair = findPair();
        Region survivor = base(partition.cellAt(0, 0), "Keep");
        Region apart = base(pair.apart(), "Far");
        assertTrue(overlap(partition.bounds(pair.apart()), partition.bounds(partition.cellAt(0, 0))));
        assertTrue(message(() -> service.mergeBase(survivor.id(), apart.id())).contains("do not touch"));
        assertEquals(2, service.baseRegions(world).size());
    }

    @Test
    void theModelAndTheBruteForceCheckAgree() {
        Pair pair = findPair();
        Region survivor = base(partition.cellAt(0, 0), "Keep");
        Region touching = base(pair.touching(), "Near");
        Region apart = base(pair.apart(), "Far");
        assertTrue(bruteTouch(partition.cellAt(0, 0), pair.touching()));
        assertFalse(bruteTouch(partition.cellAt(0, 0), pair.apart()));
        service.checkMerge(survivor.id(), touching.id());
        assertThrows(IllegalArgumentException.class, () -> service.checkMerge(survivor.id(), apart.id()));
    }

    @Test
    void mergeRefusesTheSameRegionAndAnAlreadyMergedPair() {
        Pair pair = findPair();
        Region survivor = base(partition.cellAt(0, 0), "Keep");
        Region merged = base(pair.touching(), "Drop");
        assertTrue(message(() -> service.mergeBase(survivor.id(), survivor.id())).contains("same region"));
        service.mergeBase(survivor.id(), merged.id());
        assertTrue(message(() -> service.mergeBase(survivor.id(), merged.id())).contains("same region"));
        assertTrue(message(() -> service.mergeBase(merged.id(), survivor.id())).contains("same region"));
    }

    @Test
    void anAlreadyMergedPairIsRefusedInEitherDirection() throws Exception {
        Pair p = findPair();
        Region a = base(p.touching(), "A");
        Region b = base(p.touchingAgain(), "B");
        service.mergeBase(a.id(), b.id());
        assertThrows(IllegalArgumentException.class, () -> service.checkMerge(a.id(), b.id()),
                "the same pair again");
        assertThrows(IllegalArgumentException.class, () -> service.checkMerge(b.id(), a.id()),
                "the merged region as survivor");
        assertThrows(IllegalArgumentException.class, () -> service.checkMerge(b.id(), b.id()),
                "the same region");
    }

    @Test
    void mergingAMergedRegionInBothDirectionsFollowsTheChain() {
        Pair pair = findPair();
        Region a = base(partition.cellAt(0, 0), "A");
        Region b = base(pair.touching(), "B");
        service.mergeBase(a.id(), b.id());
        // b was merged into a. Now merge a into c, a region that touches a's cells.
        Region c = base(pair.touchingAgain(), "C");
        service.mergeBase(c.id(), a.id());
        assertEquals(c.id(), service.region(a.id()).orElseThrow().id());
        assertEquals(c.id(), service.region(b.id()).orElseThrow().id());
        assertEquals(List.of("C"), service.baseRegions(world).stream().map(Region::name).toList());
        assertEquals(c.id(), service.region(a.id()).orElseThrow().id());
    }

    @Test
    void mergeOfAMergedRegionKeepsTheEarlierMergeAfterARestart() throws Exception {
        Pair pair = findPair();
        Region a = base(partition.cellAt(0, 0), "A");
        Region b = base(pair.touching(), "B");
        service.mergeBase(a.id(), b.id());
        restart();
        assertEquals(a.id(), service.region(b.id()).orElseThrow().id());
        assertEquals(List.of("A"), service.baseRegions(world).stream().map(Region::name).toList());
        assertEquals(a.id(), service.baseRegion(world, column(pair.touching().x()),
                column(pair.touching().z())).orElseThrow().id());
    }

    @Test
    void theHistoryOfTheSurvivorShowsBothRegions() throws Exception {
        Pair pair = findPair();
        Region a = base(partition.cellAt(0, 0), "A");
        Region b = base(pair.touching(), "B");
        service.mergeBase(a.id(), b.id());
        service.save().get(10, TimeUnit.SECONDS);
        List<HistoryEvent> events = service.history(a.id(), 20).get(10, TimeUnit.SECONDS);
        List<String> types = new ArrayList<>();
        for (HistoryEvent event : events) {
            types.add(event.type().toString());
        }
        assertTrue(types.contains(WorldCoreService.REGION_MERGED), types.toString());
        assertEquals(2, types.stream().filter("worldcore:region_created"::equals).count());
        // The merged region's own history is kept, and it reads the same as the survivor's.
        assertEquals(events, service.history(b.id(), 20).get(10, TimeUnit.SECONDS));
    }

    @Test
    void theStateIsTheSameAfterARestart() throws Exception {
        Pair pair = findPair();
        Region a = base(partition.cellAt(0, 0), "Keep");
        Region b = base(pair.touching(), "Drop");
        service.setTag(a.id(), TAG_WILD, true);
        service.setTag(b.id(), TAG_SAFE, true);
        service.mergeBase(a.id(), b.id());
        service.renameBase(a.id(), "Kept");
        Region other = base(pair.apart(), "Far");
        service.retypeBase(other.id(), Key.parse("worldcore:far"));
        List<Region> before = List.copyOf(service.baseRegions(world));
        Set<Key> tagsBefore = service.tags(a.id());

        restart();

        assertEquals(before, service.baseRegions(world));
        assertEquals(tagsBefore, service.tags(a.id()));
        assertEquals(a.id(), service.region(b.id()).orElseThrow().id());
        assertEquals(Set.of(TAG_WILD, TAG_SAFE), service.tags(a.id()));
        assertEquals(Key.parse("worldcore:far"), service.region(other.id()).orElseThrow().type());
        // The name index agrees: the merged region's old name is free again, and the survivor's name is taken.
        assertTrue(message(() -> service.renameBase(other.id(), "KEPT")).contains("already named"));
    }

    @Test
    void mergedRecordsDoNotKeepTheirOwnProperties() throws Exception {
        Pair pair = findPair();
        Region a = base(partition.cellAt(0, 0), "A");
        Region b = base(pair.touching(), "B");
        alpha().setProperty(b.id(), NOTE_KEY, "gone");
        service.mergeBase(a.id(), b.id());
        restart();
        assertFalse(service.properties(a.id()).containsKey(NOTE));
        assertTrue(service.properties(b.id()).isEmpty());
    }

    private static int column(int cellCoordinate) {
        return cellCoordinate * CELL + CELL / 2;
    }

    private Namespace alpha() {
        Plugin plugin = mock(Plugin.class);
        when(plugin.getName()).thenReturn("Alpha");
        return service.claim(plugin);
    }
}
