package dev.example.worldcore.service;

import dev.example.worldcore.api.Box;
import dev.example.worldcore.api.Key;
import dev.example.worldcore.api.Region;
import dev.example.worldcore.api.WorldCore;
import dev.example.worldcore.api.event.SettlementChangeEvent;
import dev.example.worldcore.api.BiomeGroup;
import dev.example.worldcore.geo.Cell;
import dev.example.worldcore.geo.Partition;
import dev.example.worldcore.storage.Snapshot;
import dev.example.worldcore.storage.WriteBehind;
import dev.example.worldcore.testing.RecordingActionBar;
import dev.example.worldcore.testsupport.TestServices;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The administrator overlay methods of the service, and the rules that only the service applies. */
class WorldCoreServiceOverlayTest {

    private static final long SEED = 7L;
    private static final Key ZONE = new Key("alpha", "zone");
    private static final Key HOT = new Key("alpha", "hot");

    private final UUID world = UUID.randomUUID();
    private final List<SettlementChangeEvent> events = new ArrayList<>();
    private WorldCoreService service;

    @BeforeEach
    void setUp() {
        WriteBehind writer = TestServices.writer();
        service = new WorldCoreService(new Snapshot(List.of(), List.of(), List.of(), List.of(), List.of(), Set.of()),
                writer, () -> 1_000L, (loaded, chunkX, chunkZ) -> true,
                Logger.getLogger(WorldCoreServiceOverlayTest.class.getName()), new RecordingActionBar(), TestServices.NO_SIDEBAR, TestServices.NO_ATTACKERS, TestServices.NO_CONTAINERS, events::add);
        service.registerWorld(world, "overworld", SEED);
    }

    @Test
    void saveOverlayRefusesBadArguments() {
        Cell cell = new Partition(SEED, Partition.DEFAULT_CELL_SIZE).cellAt(0, 0);
        Region base = service.materialise(world, cell, BiomeGroup.FOREST);
        Box box = new Box(0, -64, 0, 9, 319, 9);

        assertThrows(IllegalArgumentException.class, () -> service.saveOverlay(UUID.randomUUID(), world, "Ghost",
                WorldCore.SETTLEMENT, box, "worldcore", 0));
        assertThrows(IllegalArgumentException.class, () -> service.saveOverlay(base.id(), world, "Base",
                WorldCore.SETTLEMENT, box, "worldcore", 0));
        Region camp = service.saveOverlay(null, world, "Camp", WorldCore.SETTLEMENT, box, "worldcore", 0);
        assertThrows(IllegalArgumentException.class, () -> service.saveOverlay(camp.id(), world, "Camp", ZONE,
                box, "worldcore", 0));
        assertThrows(IllegalArgumentException.class, () -> service.saveOverlay(null, world, "Camp",
                WorldCore.SETTLEMENT, box, " ", 0));
        assertThrows(IllegalArgumentException.class, () -> service.saveOverlay(null, world, "a".repeat(256),
                WorldCore.SETTLEMENT, box, "worldcore", 0));
        assertThrows(IllegalArgumentException.class, () -> service.saveOverlay(null, world, "Long",
                WorldCore.SETTLEMENT, new Box(0, -64, 0, 4096, 319, 0), "worldcore", 0));
    }

    @Test
    void priorityDecidesTheOrderAndAnUpdateKeepsTheCreationTime() {
        Region low = service.saveOverlay(null, world, "Low", WorldCore.SETTLEMENT,
                new Box(-20, -64, -20, 99, 319, 99), Region.OWNER_WORLDCORE, 0);
        Region high = service.saveOverlay(null, world, "High", ZONE, new Box(0, -64, 0, 9, 319, 9),
                Region.OWNER_ADMIN, 4);
        assertEquals(List.of(high, low), service.overlays(world, 5, 0, 5));

        Region raised = service.saveOverlay(low.id(), world, "Low", WorldCore.SETTLEMENT,
                new Box(-20, -64, -20, 99, 319, 99), Region.OWNER_WORLDCORE, 9);
        assertEquals(low.createdAt(), raised.createdAt());
        assertEquals(List.of(raised, high), service.overlays(world, 5, 0, 5));
    }

    @Test
    void removeOverlayReportsWhetherAnOverlayWasRemovedAndDropsItsTags() {
        Region camp = service.saveOverlay(null, world, "Camp", WorldCore.SETTLEMENT,
                new Box(0, -64, 0, 9, 319, 9), Region.OWNER_WORLDCORE, 0);
        service.setTag(camp.id(), HOT, true);

        assertTrue(service.removeOverlay(camp.id()));
        assertFalse(service.removeOverlay(camp.id()));
        assertTrue(service.region(camp.id()).isEmpty());
        assertTrue(service.tags(camp.id()).isEmpty());
        assertEquals(2, events.size());
        assertTrue(events.get(1).getAfter().isEmpty());
    }

    @Test
    void removeOverlayRefusesABaseRegion() {
        Cell cell = new Partition(SEED, Partition.DEFAULT_CELL_SIZE).cellAt(0, 0);
        Region base = service.materialise(world, cell, BiomeGroup.FOREST);

        assertThrows(IllegalArgumentException.class, () -> service.removeOverlay(base.id()));
    }

    @Test
    void overlaysAreNotBaseRegionsAndDoNotChangeTheBaseRegionList() {
        Cell cell = new Partition(SEED, Partition.DEFAULT_CELL_SIZE).cellAt(0, 0);
        Region base = service.materialise(world, cell, BiomeGroup.FOREST);
        service.saveOverlay(null, world, "Camp", WorldCore.SETTLEMENT, new Box(0, -64, 0, 9, 319, 9),
                Region.OWNER_WORLDCORE, 0);

        assertEquals(List.of(base), List.copyOf(service.baseRegions(world)));
        assertEquals(1, service.baseRegions(world).size());
    }

    @Test
    void settlementsOfAnOrphanedNamespaceAreCountedAndListed() {
        service.saveOverlay(null, world, "Camp", WorldCore.SETTLEMENT, new Box(0, -64, 0, 9, 319, 9), "gamma", 0);

        assertEquals(1, service.namespaceUsage("gamma").overlays());
        assertTrue(service.namespaces().stream().anyMatch(status -> status.name().equals("gamma")
                && !status.active()));
        assertTrue(service.settlements().isEmpty());
    }

    @Test
    void aSettlementFiresAnEventAfterItIsVisibleAndCreatingOneRecordsHistory() {
        Region camp = service.saveOverlay(null, world, "Camp", WorldCore.SETTLEMENT,
                new Box(0, -64, 0, 9, 319, 9), Region.OWNER_WORLDCORE, 0);

        assertEquals(1, events.size());
        assertEquals(Optional.of(camp), events.get(0).getAfter());
        assertTrue(events.get(0).getBefore().isEmpty());
        assertEquals(Optional.of(camp), service.settlement(world, 5, 0, 5));
    }

    @Test
    void allOverlaysOfAWorldListInOverlayOrderWhateverTheirOwner() {
        Region zone = service.saveOverlay(null, world, "Zone", ZONE, new Box(0, -64, 0, 9, 319, 9), "alpha", 1);
        Region camp = service.saveOverlay(null, world, "Camp", WorldCore.SETTLEMENT,
                new Box(0, -64, 0, 9, 319, 9), Region.OWNER_WORLDCORE, 0);

        assertEquals(List.of(zone, camp), service.overlaysOf(world));
        assertFalse(service.overlaysOf(UUID.randomUUID()).contains(zone));
    }
}
