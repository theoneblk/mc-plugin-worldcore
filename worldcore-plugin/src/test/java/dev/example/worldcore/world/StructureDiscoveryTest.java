package dev.example.worldcore.world;

import dev.example.worldcore.api.Box;
import dev.example.worldcore.api.Key;
import dev.example.worldcore.api.Region;
import dev.example.worldcore.api.WorldCore;
import dev.example.worldcore.service.WorldCoreService;
import dev.example.worldcore.storage.H2Storage;
import dev.example.worldcore.storage.Snapshot;
import dev.example.worldcore.storage.WriteBehind;
import dev.example.worldcore.testing.RecordingActionBar;
import dev.example.worldcore.testsupport.TestServices;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Village discovery: the queue, the budget, the rules for making a settlement, and what is remembered. */
class StructureDiscoveryTest {

    private static final String PLAINS = "minecraft:village_plains";
    private static final StructureDiscovery.Settings SETTINGS =
            new StructureDiscovery.Settings(Set.of(PLAINS), StructureDiscovery.Settings.DEFAULT_MARGIN);
    private static final Key SETTLEMENT = WorldCore.SETTLEMENT;
    private static final Box FIRST_VILLAGE = new Box(0, 60, 0, 19, 80, 19);

    private final UUID world = UUID.randomUUID();
    private static final Logger log = Logger.getLogger(StructureDiscoveryTest.class.getName());
    private final CapturingHandler warnings = new CapturingHandler();
    private final FakeSource source = new FakeSource();
    private WorldCoreService service;
    private StructureDiscovery discovery;

    @BeforeEach
    void setUp() {
        log.addHandler(warnings);
        source.worlds.put(world, "overworld");
        source.main = world;
        source.loaded.add(new Place(world, 0, 0));
        service = newService(TestServices.writer(), new Snapshot(List.of(), List.of(), List.of(), List.of(),
                List.of(), Set.of()));
        service.registerWorld(world, "overworld", 7L);
        discovery = new StructureDiscovery(service, source, SETTINGS, log);
    }

    private static WorldCoreService newService(WriteBehind writer, Snapshot snapshot) {
        return new WorldCoreService(snapshot, writer, () -> 1_000L, (loaded, chunkX, chunkZ) -> true, log,
                new RecordingActionBar(), TestServices.NO_SIDEBAR, TestServices.NO_ATTACKERS, TestServices.NO_CONTAINERS, changes -> { });
    }

    @Test
    void aVillageBecomesAWorldcoreSettlementWithItsMargin() {
        source.village(0, 0, PLAINS, FIRST_VILLAGE);
        discovery.enqueue(world, 0, 0);
        discovery.run();

        List<Region> settlements = service.overlaysOf(world).stream()
                .filter(overlay -> SETTLEMENT.equals(overlay.type())).toList();
        assertEquals(1, settlements.size());
        Region settlement = settlements.getFirst();
        assertEquals(Region.OWNER_WORLDCORE, settlement.owner());
        assertEquals("Millhollow", settlement.name());
        assertEquals(new Box(-8, 52, -8, 27, 88, 27), settlement.bounds());
        assertTrue(settlement.overlay());
    }

    @Test
    void otherStructuresAreNotSettled() {
        source.village(0, 0, "minecraft:pillager_outpost", FIRST_VILLAGE);
        discovery.enqueue(world, 0, 0);
        discovery.run();
        assertTrue(service.overlaysOf(world).isEmpty());
    }

    @Test
    void eachRunChecksAtMostEightChunksAndTheRestWait() {
        for (int i = 0; i < 20; i++) {
            source.loaded.add(new Place(world, i, 1));
            discovery.enqueue(world, i, 1);
        }
        discovery.run();
        assertEquals(8, source.lookups.size());
        assertEquals(12, discovery.waiting());
        discovery.run();
        assertEquals(16, source.lookups.size());
        discovery.run();
        assertEquals(20, source.lookups.size());
        assertEquals(0, discovery.waiting());
    }

    @Test
    void aChunkWaitingTwiceIsCheckedOnce() {
        discovery.enqueue(world, 3, 3);
        discovery.enqueue(world, 3, 3);
        discovery.enqueue(world, 3, 3);
        assertEquals(1, discovery.waiting());
    }

    @Test
    void anUnloadedChunkIsDroppedWithoutUsingTheBudget() {
        for (int i = 0; i < 9; i++) {
            discovery.enqueue(world, 100 + i, 0);
        }
        List<Place> real = new ArrayList<>();
        for (int i = 1; i <= 8; i++) {
            source.loaded.add(new Place(world, i, 5));
            real.add(new Place(world, i, 5));
            discovery.enqueue(world, i, 5);
        }
        discovery.run();
        assertEquals(real, source.lookups);
        assertEquals(0, discovery.waiting());
    }

    @Test
    void anUnloadedWorldIsDroppedWithoutUsingTheBudget() {
        UUID gone = UUID.randomUUID();
        for (int i = 0; i < 8; i++) {
            discovery.enqueue(gone, i, 0);
        }
        source.loaded.add(new Place(world, 1, 1));
        discovery.enqueue(world, 1, 1);
        discovery.run();
        assertEquals(List.of(new Place(world, 1, 1)), source.lookups);
    }

    @Test
    void aWorldNotActiveInWorldCoreIsDropped() {
        UUID inactive = UUID.randomUUID();
        source.worlds.put(inactive, "unregistered");
        source.loaded.add(new Place(inactive, 0, 0));
        discovery.enqueue(inactive, 0, 0);
        discovery.run();
        assertTrue(source.lookups.isEmpty());
        assertEquals(0, discovery.waiting());
    }

    @Test
    void aWorldThatIsDeactivatedLaterIsDropped() {
        discovery.enqueue(world, 0, 0);
        service.deactivateWorldsExcept(Set.of());
        discovery.run();
        assertTrue(source.lookups.isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"worldcore", "worldcore:admin", "alpha"})
    void aSettlementOfAnyOwnerStopsADuplicate(String owner) {
        service.saveOverlay(null, world, "Existing", SETTLEMENT, new Box(-40, 0, -40, 40, 255, 40), owner, 0);
        source.village(0, 0, PLAINS, FIRST_VILLAGE);
        discovery.enqueue(world, 0, 0);
        discovery.run();
        assertEquals(1, service.overlaysOf(world).size());
    }

    @Test
    void aNonOverlappingSettlementDoesNotStopADiscovery() {
        service.saveOverlay(null, world, "Far", SETTLEMENT, new Box(500, 0, 500, 520, 255, 520), "alpha", 0);
        source.village(0, 0, PLAINS, FIRST_VILLAGE);
        discovery.enqueue(world, 0, 0);
        discovery.run();
        assertEquals(2, service.overlaysOf(world).size());
    }

    @Test
    void anIgnoredVillageIsSkipped() {
        service.ignoreStructure(world, 0, 0);
        source.village(0, 0, PLAINS, FIRST_VILLAGE);
        discovery.enqueue(world, 0, 0);
        discovery.run();
        assertTrue(service.overlaysOf(world).isEmpty());
    }

    @Test
    void deletingASettlementIgnoresItsVillage() {
        source.village(0, 0, PLAINS, FIRST_VILLAGE);
        discovery.enqueue(world, 0, 0);
        discovery.run();
        Region settlement = service.overlaysOf(world).getFirst();

        assertTrue(service.removeOverlay(settlement.id()));
        assertTrue(service.isStructureIgnored(world, 0, 0));
        discovery.enqueue(world, 0, 0);
        discovery.run();
        assertTrue(service.overlaysOf(world).isEmpty());
    }

    @Test
    void theLargerOfTwoOverlappingStructuresWinsWhicheverLoadsFirst() {
        String portal = "minecraft:ruined_portal";
        Box small = new Box(2, 60, 34, 6, 65, 38); // inside the village's margin, with another centre chunk
        Box large = new Box(0, 60, 0, 60, 80, 60);
        for (boolean villageFirst : List.of(true, false)) {
            service = newService(TestServices.writer(), new Snapshot(List.of(), List.of(), List.of(), List.of(),
                    List.of(), Set.of()));
            service.registerWorld(world, "overworld", 7L);
            discovery = new StructureDiscovery(service, source,
                    new StructureDiscovery.Settings(Set.of(PLAINS, portal), 8), log);
            source.loaded.add(new Place(world, 1, 0));
            source.villages.clear();
            source.village(villageFirst ? 0 : 1, 0, PLAINS, large);
            source.village(villageFirst ? 1 : 0, 0, portal, small);
            for (int pass = 0; pass < 2; pass++) { // chunks load again and again
                discovery.enqueue(world, 0, 0);
                discovery.enqueue(world, 1, 0);
                discovery.run();
            }
            assertEquals(new Box(-8, 52, -8, 68, 88, 68), service.settlement(world, 4, 62, 36).orElseThrow().bounds());
            assertEquals(villageFirst ? 1 : 2, service.settlements().size());
        }
    }

    @Test
    void aDiscoveredSettlementHasItsStructure() {
        source.village(0, 0, PLAINS, FIRST_VILLAGE);
        discovery.enqueue(world, 0, 0);
        discovery.run();
        Region settlement = service.settlements().iterator().next();
        assertEquals(PLAINS, structureOf(settlement));
    }

    @Test
    void anOlderSettlementGetsItsStructureFromTheOneItWasMadeFrom() {
        Region old = service.saveOverlay(null, world, "Old", SETTLEMENT, new Box(-8, 52, -8, 27, 88, 27),
                Region.OWNER_WORLDCORE, 0);
        source.village(0, 0, "minecraft:igloo", new Box(8, 60, 8, 9, 61, 9)); // same centre chunk, other centre
        source.village(0, 0, PLAINS, FIRST_VILLAGE);
        discovery = new StructureDiscovery(service, source,
                new StructureDiscovery.Settings(Set.of(PLAINS, "minecraft:igloo"), 8), log);
        discovery.enqueue(world, 0, 0);
        discovery.run();
        assertEquals(PLAINS, structureOf(old));
        assertEquals(1, service.settlements().size());
    }

    @Test
    void aLargerStructureWithTheSameCentreChunkIsStillSettled() {
        source.village(0, 0, "minecraft:igloo", new Box(8, 60, 8, 9, 61, 9));
        source.village(0, 0, PLAINS, FIRST_VILLAGE);
        discovery = new StructureDiscovery(service, source,
                new StructureDiscovery.Settings(Set.of(PLAINS, "minecraft:igloo"), 8), log);
        discovery.enqueue(world, 0, 0);
        discovery.run();
        assertEquals(PLAINS, structureOf(service.settlement(world, 8, 60, 8).orElseThrow()));
    }

    private String structureOf(Region settlement) {
        return service.property(settlement.id(), WorldCore.STRUCTURE).orElseThrow().value();
    }

    @Test
    void aChangedMarginDoesNotSettleAStructureTwice() {
        source.village(0, 0, PLAINS, FIRST_VILLAGE);
        discovery.enqueue(world, 0, 0);
        discovery.run();
        discovery = new StructureDiscovery(service, source, new StructureDiscovery.Settings(Set.of(PLAINS), 32), log);
        discovery.enqueue(world, 0, 0);
        discovery.run();
        assertEquals(1, service.settlements().size());
    }

    @Test
    void renamingASettlementDoesNotIgnoreItsVillage() {
        source.village(0, 0, PLAINS, FIRST_VILLAGE);
        discovery.enqueue(world, 0, 0);
        discovery.run();
        Region settlement = service.overlaysOf(world).getFirst();
        service.saveOverlay(settlement.id(), world, "Renamed", SETTLEMENT, settlement.bounds(),
                Region.OWNER_WORLDCORE, 0);
        assertFalse(service.isStructureIgnored(world, 0, 0));
    }

    @Test
    void negativeCoordinatesUseTheRoundedDownCentreChunk() {
        Box negative = new Box(-40, 60, -40, -20, 80, -20);
        source.loaded.add(new Place(world, -2, -2));
        source.village(-2, -2, PLAINS, negative);
        discovery.enqueue(world, -2, -2);
        discovery.run();
        Region settlement = service.overlaysOf(world).getFirst();
        assertEquals(new Box(-48, 52, -48, -12, 88, -12), settlement.bounds());

        service.removeOverlay(settlement.id());
        assertTrue(service.isStructureIgnored(world, -2, -2));
        assertFalse(service.isStructureIgnored(world, -3, -2));
    }

    @Test
    void aFailingLookupIsLoggedOnceAndDoesNotStopTheRun() {
        source.failure = new IllegalStateException("boom");
        source.loaded.add(new Place(world, 1, 1));
        source.loaded.add(new Place(world, 2, 2));
        discovery.enqueue(world, 1, 1);
        discovery.enqueue(world, 2, 2);
        discovery.run();
        assertEquals(2, source.lookups.size());
        assertEquals(0, discovery.waiting());
        assertEquals(1, warnings.count(Level.WARNING));

        source.failure = null;
        source.village(0, 0, PLAINS, FIRST_VILLAGE);
        discovery.enqueue(world, 0, 0);
        discovery.run();
        assertEquals(1, service.overlaysOf(world).size());
        assertEquals(1, warnings.count(Level.WARNING));
    }

    @Test
    void aVillageTooLargeToSettleIsSkippedWithOneLine() {
        Box huge = new Box(0, 60, 0, 16 * 300, 80, 10);
        source.village(0, 0, PLAINS, huge);
        source.loaded.add(new Place(world, 1, 0));
        source.village(1, 0, PLAINS, huge);
        discovery.enqueue(world, 0, 0);
        discovery.enqueue(world, 1, 0);
        discovery.run();
        assertTrue(service.overlaysOf(world).isEmpty());
        assertEquals(1, warnings.count(Level.WARNING));
    }

    @Test
    void theMarginIsWhatTheConfigSays() {
        StructureDiscovery.Settings wide = new StructureDiscovery.Settings(Set.of(PLAINS), 0);
        discovery = new StructureDiscovery(service, source, wide, log);
        source.village(0, 0, PLAINS, FIRST_VILLAGE);
        discovery.enqueue(world, 0, 0);
        discovery.run();
        assertEquals(FIRST_VILLAGE, service.overlaysOf(world).getFirst().bounds());
    }

    @Test
    void ignoredVillagesSurviveARestartAndDeletedOnesStayDeleted(@TempDir Path dir) throws Exception {
        Path path = dir.resolve("worldcore");
        H2Storage storage = new H2Storage(path);
        WriteBehind writer = new WriteBehind(storage, log, () -> 1_000L);
        WorldCoreService first = newService(writer, storage.loadAll());
        first.registerWorld(world, "overworld", 7L);
        first.ignoreStructure(world, -5, 9);
        StructureDiscovery firstDiscovery = new StructureDiscovery(first, source, SETTINGS, log);
        source.village(0, 0, PLAINS, FIRST_VILLAGE);
        firstDiscovery.enqueue(world, 0, 0);
        firstDiscovery.run();
        Region settlement = first.overlaysOf(world).getFirst();
        first.removeOverlay(settlement.id());
        writer.flush().get(10, TimeUnit.SECONDS);
        assertEquals(List.of(), writer.close(Duration.ofSeconds(30)));

        H2Storage reopened = new H2Storage(path);
        WriteBehind reopenedWriter = new WriteBehind(reopened, log, () -> 2_000L);
        try {
            WorldCoreService second = newService(reopenedWriter, reopened.loadAll());
            second.registerWorld(world, "overworld", 7L);
            assertTrue(second.isStructureIgnored(world, -5, 9));
            assertTrue(second.isStructureIgnored(world, 0, 0));
            StructureDiscovery secondDiscovery = new StructureDiscovery(second, source, SETTINGS, log);
            secondDiscovery.enqueue(world, 0, 0);
            secondDiscovery.run();
            assertTrue(second.overlaysOf(world).isEmpty());
        } finally {
            reopenedWriter.close(Duration.ofSeconds(30));
        }
    }

    @Test
    void theStructureSettingsAreReadWithDefaults() {
        assertEquals(StructureDiscovery.Settings.DEFAULT_MARGIN, StructureDiscovery.margin(null, log));
        assertEquals(0, StructureDiscovery.margin(0, log));
        assertEquals(64, StructureDiscovery.margin(64, log));
        assertEquals(StructureDiscovery.Settings.DEFAULT_MARGIN, StructureDiscovery.margin(65, log));
        assertEquals(StructureDiscovery.Settings.DEFAULT_MARGIN, StructureDiscovery.margin(-1, log));
        assertEquals(StructureDiscovery.Settings.DEFAULT_MARGIN, StructureDiscovery.margin("8", log));
        assertEquals(3, warnings.count(Level.WARNING));
    }

    @Test
    void aStructureWithoutANamespaceMeansMinecraft() {
        assertEquals(Optional.of(PLAINS), StructureDiscovery.structureKey("village_plains"));
        assertEquals(Optional.of("alpha:village"), StructureDiscovery.structureKey("alpha:village"));
        assertEquals(Optional.empty(), StructureDiscovery.structureKey("not a key"));
    }

    @Test
    void theShippedConfigListsTheDefaultStructures() {
        org.bukkit.configuration.file.YamlConfiguration config =
                org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(new java.io.InputStreamReader(
                        StructureDiscovery.class.getResourceAsStream("/config.yml"),
                        java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(StructureDiscovery.Settings.DEFAULT_STRUCTURES, config.getStringList("settlements.structures"));
    }

    @Test
    void theSettingsCopyTheStructureSet() {
        Set<String> keys = new HashSet<>(Set.of(PLAINS));
        StructureDiscovery.Settings copy = new StructureDiscovery.Settings(keys, 8);
        keys.add("minecraft:village_desert");
        assertEquals(Set.of(PLAINS), copy.structures());
        assertThrows(UnsupportedOperationException.class, () -> copy.structures().clear());
    }

    /** A place in a world, for the fake server. */
    private record Place(UUID world, int chunkX, int chunkZ) {
    }

    /** A server stand-in: worlds, loaded chunks, and the villages in each chunk. */
    private static final class FakeSource implements StructureDiscovery.Source {
        private final Map<UUID, String> worlds = new HashMap<>();
        private final Set<Place> loaded = new HashSet<>();
        private final Map<Place, List<StructureDiscovery.Structure>> villages = new HashMap<>();
        private final List<Place> lookups = new ArrayList<>();
        private UUID main;
        private RuntimeException failure;

        void village(int chunkX, int chunkZ, String structure, Box box) {
            villages.computeIfAbsent(new Place(main, chunkX, chunkZ), key -> new ArrayList<>())
                    .add(new StructureDiscovery.Structure(structure, box));
        }

        @Override
        public Optional<String> worldName(UUID id) {
            return Optional.ofNullable(worlds.get(id));
        }

        @Override
        public UUID mainWorld() {
            return main;
        }

        @Override
        public boolean chunkLoaded(UUID id, int chunkX, int chunkZ) {
            return loaded.contains(new Place(id, chunkX, chunkZ));
        }

        @Override
        public List<StructureDiscovery.Structure> structuresIn(UUID id, int chunkX, int chunkZ) {
            Place place = new Place(id, chunkX, chunkZ);
            lookups.add(place);
            if (failure != null) {
                throw failure;
            }
            return villages.getOrDefault(place, List.of());
        }
    }

    /** Keeps the warnings a test produces, so a test can count them. */
    private static final class CapturingHandler extends Handler {
        private final List<LogRecord> records = new ArrayList<>();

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

        long count(Level level) {
            return records.stream().filter(record -> record.getLevel().equals(level)).count();
        }
    }
}
