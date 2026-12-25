package dev.example.worldcore.world;

import dev.example.worldcore.api.Region;
import dev.example.worldcore.api.event.PlayerRegionChangeEvent;
import dev.example.worldcore.geo.Cell;
import dev.example.worldcore.geo.Partition;
import dev.example.worldcore.service.WorldCoreService;
import dev.example.worldcore.storage.RegionRow;
import dev.example.worldcore.storage.Snapshot;
import dev.example.worldcore.storage.WorldRow;
import dev.example.worldcore.testsupport.TestServices;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import dev.example.worldcore.api.Box;
import dev.example.worldcore.api.Key;
import dev.example.worldcore.api.WorldCore;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RegionTrackerTest {

    private static final long SEED = 7L;
    private static final int CELL = Partition.DEFAULT_CELL_SIZE;

    private final Partition partition = new Partition(SEED, CELL);
    private final UUID overworldId = UUID.randomUUID();
    private final UUID netherId = UUID.randomUUID();
    private final UUID hillId = UUID.randomUUID();
    private final UUID netherHillId = UUID.randomUUID();

    private World overworld;
    private World nether;
    private WorldCoreService service;
    private List<PlayerRegionChangeEvent> published;
    private RegionTracker tracker;
    private Player player;

    @BeforeEach
    void setUp() {
        Cell hill = partition.cellAt(40, 40);
        Snapshot snapshot = new Snapshot(
                List.of(new WorldRow(overworldId, "overworld", SEED, CELL, true),
                        new WorldRow(netherId, "nether", SEED, CELL, true)),
                List.of(new RegionRow(hillId, overworldId, hill.x(), hill.z(), "Mossy Hill", "worldcore:forest",
                                "worldcore", 1L, null),
                        new RegionRow(netherHillId, netherId, hill.x(), hill.z(), "Ash Hill", "worldcore:nether",
                                "worldcore", 1L, null)),
                List.of(), List.of(), List.of(), Set.of());
        service = TestServices.service(snapshot, TestServices.writer());
        overworld = world(overworldId);
        nether = world(netherId);
        published = new ArrayList<>();
        tracker = new RegionTracker(service, published::add);
        player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
    }

    private static World world(UUID id) {
        World world = mock(World.class);
        when(world.getUID()).thenReturn(id);
        return world;
    }

    /** Inside the Mossy Hill cell, which is the cell around block (40, 40). */
    private Location inside(World world) {
        return new Location(world, 40.5, 64, 40.5);
    }

    /** Far away from every region. */
    private Location outside(World world) {
        return new Location(world, 1_000.5, 64, 1_000.5);
    }

    private void move(Location from, Location to) {
        tracker.onMove(new PlayerMoveEvent(player, from, to));
    }

    @Test
    void walkingInsideARegionPublishesOnlyTheEntry() {
        move(outside(overworld), inside(overworld));
        move(inside(overworld), new Location(overworld, 60.5, 64, 60.5));
        move(new Location(overworld, 60.5, 64, 60.5), new Location(overworld, 80.5, 64, 90.5));

        assertEquals(1, published.size());
        assertEquals(List.of("Mossy Hill"), names(published.get(0).getEntered()));
        assertTrue(published.get(0).getLeft().isEmpty());
    }

    @Test
    void crossingOutPublishesTheLeftRegionAndNoEntry() {
        move(outside(overworld), inside(overworld));
        Location leaving = outside(overworld);
        move(inside(overworld), leaving);

        assertEquals(2, published.size());
        PlayerRegionChangeEvent left = published.get(1);
        assertEquals(List.of("Mossy Hill"), names(left.getLeft()));
        assertTrue(left.getEntered().isEmpty());
        assertEquals(leaving, left.getTo());
    }

    @Test
    void aMoveWithinOneBlockPublishesNothing() {
        move(outside(overworld), inside(overworld));
        move(new Location(overworld, 40.1, 64, 40.1), new Location(overworld, 40.9, 64.4, 40.2));
        move(new Location(overworld, 40.9, 64, 40.2), new Location(overworld, 40.95, 64.9, 40.6));

        assertEquals(1, published.size());
    }

    @Test
    void aMoveFromOutsideToAnotherPlaceOutsideRegionsPublishesNothing() {
        move(outside(overworld), new Location(overworld, 2_000.5, 64, 2_000.5));

        assertTrue(published.isEmpty());
    }

    @Test
    void teleportingIntoARegionPublishesTheEntryAtTheDestination() {
        Location destination = inside(overworld);
        tracker.onTeleport(new PlayerTeleportEvent(player, outside(overworld), destination));

        assertEquals(1, published.size());
        assertEquals(List.of("Mossy Hill"), names(published.get(0).getEntered()));
        assertEquals(destination, published.get(0).getTo());
    }

    @Test
    void joiningInsideARegionPublishesTheEntry() {
        when(player.getLocation()).thenReturn(inside(overworld));
        tracker.onJoin(new PlayerJoinEvent(player, Component.empty()));

        assertEquals(1, published.size());
        assertEquals(List.of("Mossy Hill"), names(published.get(0).getEntered()));
    }

    @Test
    void changingWorldIntoARegionPublishesTheRegionOfTheNewWorld() {
        move(outside(overworld), inside(overworld));
        when(player.getLocation()).thenReturn(inside(nether));
        tracker.onWorldChange(new PlayerChangedWorldEvent(player, overworld));

        assertEquals(2, published.size());
        PlayerRegionChangeEvent change = published.get(1);
        assertEquals(List.of("Ash Hill"), names(change.getEntered()));
        assertEquals(List.of("Mossy Hill"), names(change.getLeft()));
        assertEquals(netherId, change.getEntered().get(0).world());
    }

    @Test
    void quittingPublishesNothingAndTheNextJoinInsideAgainPublishesTheEntry() {
        when(player.getLocation()).thenReturn(inside(overworld));
        tracker.onJoin(new PlayerJoinEvent(player, Component.empty()));
        tracker.onQuit(new PlayerQuitEvent(player, Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED));
        assertEquals(1, published.size());

        tracker.onJoin(new PlayerJoinEvent(player, Component.empty()));
        assertEquals(2, published.size());
        assertEquals(List.of("Mossy Hill"), names(published.get(1).getEntered()));
    }

    @Test
    void checkAllChecksEveryOnlinePlayerNotOnlyRiders() {
        Player rider = mock(Player.class);
        when(rider.getUniqueId()).thenReturn(UUID.randomUUID());
        when(rider.isInsideVehicle()).thenReturn(true);
        when(rider.getLocation()).thenReturn(inside(overworld));
        Player walker = mock(Player.class);
        when(walker.getUniqueId()).thenReturn(UUID.randomUUID());
        when(walker.isInsideVehicle()).thenReturn(false);
        when(walker.getLocation()).thenReturn(inside(overworld));

        tracker.checkAll(List.of(rider, walker));

        assertEquals(2, published.size());
        assertEquals(rider, published.get(0).getPlayer());
        assertEquals(walker, published.get(1).getPlayer());
        assertEquals(List.of("Mossy Hill"), names(published.get(1).getEntered()));

        tracker.checkAll(List.of(rider, walker));
        assertEquals(2, published.size());
    }

    @Test
    void aSettlementCreatedAroundAStandingPlayerIsNoticedByTheNextCheckAndItsRemovalToo() {
        when(player.getLocation()).thenReturn(outside(overworld));
        tracker.checkAll(List.of(player));
        assertTrue(published.isEmpty());

        Location at = outside(overworld);
        Region camp = service.saveOverlay(null, overworldId, "Camp", WorldCore.SETTLEMENT,
                around(at, 20), Region.OWNER_WORLDCORE, 0);
        tracker.checkAll(List.of(player));

        assertEquals(1, published.size());
        assertEquals(List.of("Camp"), names(published.get(0).getEntered()));
        assertEquals(List.of(), names(published.get(0).getLeft()));

        service.removeOverlay(camp.id());
        tracker.checkAll(List.of(player));

        assertEquals(2, published.size());
        assertEquals(List.of("Camp"), names(published.get(1).getLeft()));
        assertEquals(List.of(), names(published.get(1).getEntered()));
    }

    @Test
    void twoOverlaysAroundAPlayerAreListedInOverlayOrderAfterTheBaseRegion() {
        Location at = inside(overworld);
        service.saveOverlay(null, overworldId, "Wide", WorldCore.SETTLEMENT, around(at, 30),
                Region.OWNER_WORLDCORE, 0);
        service.saveOverlay(null, overworldId, "Tight", new Key("alpha", "zone"), around(at, 5),
                Region.OWNER_ADMIN, 2);
        when(player.getLocation()).thenReturn(at);

        tracker.checkAll(List.of(player));

        assertEquals(1, published.size());
        assertEquals(List.of("Mossy Hill", "Tight", "Wide"), names(published.get(0).getEntered()));
    }

    private static Box around(Location at, int radius) {
        int x = at.getBlockX();
        int z = at.getBlockZ();
        return new Box(x - radius, -64, z - radius, x + radius, 319, z + radius);
    }

    private static List<String> names(List<Region> regions) {
        return regions.stream().map(Region::name).toList();
    }
}
