package dev.example.worldcore.command;

import dev.example.worldcore.geo.Cell;
import dev.example.worldcore.geo.Partition;
import dev.example.worldcore.service.WorldCoreService;
import dev.example.worldcore.storage.PropertyId;
import dev.example.worldcore.storage.PropertyRow;
import dev.example.worldcore.storage.RegionRow;
import dev.example.worldcore.storage.Snapshot;
import dev.example.worldcore.storage.WorldRow;
import dev.example.worldcore.testsupport.TestServices;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import dev.example.worldcore.api.Box;
import dev.example.worldcore.api.Key;
import dev.example.worldcore.api.Region;
import dev.example.worldcore.api.WorldCore;
import org.bukkit.plugin.Plugin;
import dev.example.worldcore.api.PropertyKey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WorldCoreCommandTest {

    private static final long SEED = 7L;
    private static final int CELL = Partition.DEFAULT_CELL_SIZE;
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    private final Partition partition = new Partition(SEED, CELL);
    private final UUID overworldId = UUID.randomUUID();
    /** The clock the command reads, in epoch milliseconds. Tests move it to expire a confirmation. */
    private long now = 1_000_000L;
    private final UUID netherId = UUID.randomUUID();
    private final UUID emptyId = UUID.randomUUID();
    private final UUID hillId = UUID.randomUUID();
    private final UUID lakeId = UUID.randomUUID();
    private final UUID netherHillId = UUID.randomUUID();
    private final UUID emberId = UUID.randomUUID();
    private static final Key NOTE_OF_CAMP = new Key("alpha", "camp");
    private static final int HERE_X = 40;
    private static final int HERE_Z = 40;

    private World overworld;
    private World nether;
    private World empty;
    private WorldCoreService service;
    private WorldCoreCommand command;
    private Player player;
    private CommandSender console;
    private final Command bukkitCommand = mock(Command.class);

    @BeforeEach
    void setUp() {
        Cell hillCell = partition.cellAt(HERE_X, HERE_Z);
        List<PlainRegion> regions = new ArrayList<>();
        regions.add(new PlainRegion(hillId, overworldId, hillCell.x(), hillCell.z(), "Mossy Hill",
                "worldcore:forest"));
        regions.add(new PlainRegion(lakeId, overworldId, 3, 3, "Quiet Lake", "worldcore:ocean"));
        regions.add(new PlainRegion(netherHillId, netherId, hillCell.x(), hillCell.z(), "Mossy Hill",
                "worldcore:forest"));
        regions.add(new PlainRegion(emberId, netherId, 3, 3, "Ember Field", "worldcore:nether"));
        for (int i = 1; i <= 25; i++) {
            regions.add(new PlainRegion(UUID.randomUUID(), overworldId, i, 9, "Plain %02d".formatted(i),
                    "worldcore:plains"));
        }
        List<RegionRow> rows = new ArrayList<>();
        for (PlainRegion region : regions) {
            rows.add(new RegionRow(region.id(), region.world(), region.cellX(), region.cellZ(), region.name(),
                    region.type(), "worldcore", 1L, null));
        }
        Snapshot snapshot = new Snapshot(
                List.of(new WorldRow(overworldId, "overworld", SEED, CELL, true),
                        new WorldRow(netherId, "nether", SEED, CELL, true),
                        new WorldRow(emptyId, "empty", SEED, CELL, true)),
                rows,
                List.of(
                        new PropertyRow(new PropertyId(hillId, "alpha", "note"), "STRING", "hello", 1L),
                        new PropertyRow(new PropertyId(overworldId, "alpha", "level"), "DOUBLE", "3.5", 1L)), List.of(), List.of(), Set.of());
        service = TestServices.service(snapshot, TestServices.writer());

        overworld = world(overworldId, "overworld");
        nether = world(netherId, "nether");
        empty = world(emptyId, "empty");
        command = new WorldCoreCommand(service, () -> List.of(overworld, nether, empty), Runnable::run,
                () -> true, () -> now, Logger.getLogger(WorldCoreCommandTest.class.getName()), () -> 0);

        player = mock(Player.class);
        when(player.hasPermission(WorldCoreCommand.VIEW)).thenReturn(true);
        when(player.getWorld()).thenReturn(overworld);
        when(player.getLocation()).thenReturn(new Location(overworld, HERE_X + 0.5, 64, HERE_Z + 0.5));

        console = mock(CommandSender.class);
        when(console.hasPermission(WorldCoreCommand.VIEW)).thenReturn(true);
    }

    private static World world(UUID id, String name) {
        World world = mock(World.class);
        when(world.getUID()).thenReturn(id);
        when(world.getName()).thenReturn(name);
        return world;
    }

    /** A region as plain data, so the test can name it. */
    private record PlainRegion(UUID id, UUID world, int cellX, int cellZ, String name, String type) {
    }

    @Test
    void hereAlsoShowsTheOverlaysAtThePlayersPosition() {
        Region camp = service.saveOverlay(null, overworldId, "Camp", WorldCore.SETTLEMENT,
                new Box(HERE_X - 5, -64, HERE_Z - 5, HERE_X + 5, 319, HERE_Z + 5), Region.OWNER_WORLDCORE, 0);
        Plugin alpha = mock(Plugin.class);
        when(alpha.getName()).thenReturn("Alpha");
        when(alpha.isEnabled()).thenReturn(true);
        service.claim(alpha).setProperty(camp.id(), new PropertyKey<>(NOTE_OF_CAMP, String.class), "tents");

        List<String> lines = run(player, "region", "here");

        assertTrue(lines.contains("Region Mossy Hill"));
        assertTrue(lines.contains("Overlay Camp"));
        assertTrue(lines.contains("  Type: worldcore:settlement"));
        assertTrue(lines.contains("  Owner: worldcore"));
        assertTrue(lines.contains("  Id: " + camp.id()));
        assertTrue(lines.contains("  alpha:camp = tents"));
        assertTrue(indexOf(lines, "Overlay Camp") > indexOf(lines, "Region Mossy Hill"));
    }

    @Test
    void infoShowsEveryRegionAndOverlayWithTheName() {
        service.saveOverlay(null, overworldId, "Mossy Hill", WorldCore.SETTLEMENT,
                new Box(0, -64, 0, 9, 319, 9), Region.OWNER_ADMIN, 0);

        List<String> lines = run(player, "region", "info", "Mossy", "Hill");

        assertEquals(1, count(lines, "Region Mossy Hill"));
        assertEquals(1, count(lines, "Overlay Mossy Hill"));
    }

    @Test
    void historyAsksForAnIdWhenSeveralRegionsAndOverlaysHaveTheName() {
        Region camp = service.saveOverlay(null, overworldId, "Mossy Hill", WorldCore.SETTLEMENT,
                new Box(0, -64, 0, 9, 319, 9), Region.OWNER_ADMIN, 0);

        List<String> lines = run(player, "region", "history", "Mossy", "Hill");

        assertTrue(lines.contains("More than one region is named Mossy Hill; use one of these ids instead:"),
                lines.toString());
        assertTrue(lines.stream().anyMatch(line -> line.contains(camp.id().toString())));
        assertTrue(lines.stream().anyMatch(line -> line.contains("Mossy Hill - worldcore:forest")));
    }

    private List<String> run(CommandSender sender, String... args) {
        clearInvocations(sender);
        command.onCommand(sender, bukkitCommand, "worldcore", args);
        return sent(sender);
    }

    private static List<String> sent(CommandSender sender) {
        ArgumentCaptor<Component> captor = ArgumentCaptor.forClass(Component.class);
        verify(sender, atLeast(0)).sendMessage(captor.capture());
        return captor.getAllValues().stream().map(PLAIN::serialize).toList();
    }

    private static int count(List<String> lines, String text) {
        return (int) lines.stream().filter(line -> line.contains(text)).count();
    }

    private static int indexOf(List<String> lines, String text) {
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).contains(text)) {
                return i;
            }
        }
        return -1;
    }

    // ----------------------------------------------------------------- here

    @Test
    void hereShowsTheRegionAndItsPropertiesThenTheWorldsProperties() {
        List<String> lines = run(player, "region", "here");

        assertTrue(lines.contains("Region Mossy Hill"));
        assertTrue(lines.contains("  Type: worldcore:forest"));
        assertTrue(lines.contains("  Id: " + hillId));
        assertTrue(lines.contains("  alpha:note = hello"));
        assertTrue(lines.contains("  alpha:level = 3.5"));
        int regionProperty = indexOf(lines, "alpha:note");
        int worldProperty = indexOf(lines, "alpha:level");
        assertTrue(regionProperty < worldProperty, "region properties come before world properties");
    }

    @Test
    void hereSaysSoWhenThereIsNoRegion() {
        when(player.getWorld()).thenReturn(empty);
        when(player.getLocation()).thenReturn(new Location(empty, HERE_X + 0.5, 64, HERE_Z + 0.5));

        List<String> lines = run(player, "region", "here");

        assertEquals(List.of("There is no region here."), lines);
    }

    @Test
    void hereForTheConsoleSaysOnlyPlayersCan() {
        List<String> lines = run(console, "region", "here");

        assertEquals(List.of("Only players can use this."), lines);
    }

    // ----------------------------------------------------------------- info

    @Test
    void infoFindsARegionWhoseNameHasSpaces() {
        List<String> lines = run(player, "region", "info", "Mossy", "Hill");

        assertEquals(1, count(lines, "Region Mossy Hill"));
        assertTrue(lines.contains("  World: overworld"));
    }

    @Test
    void infoIgnoresCaseInNames() {
        List<String> lines = run(player, "region", "info", "mOSSY", "hILL");

        assertEquals(1, count(lines, "Region Mossy Hill"));
    }

    @Test
    void infoAcceptsAUuid() {
        List<String> lines = run(player, "region", "info", lakeId.toString());

        assertTrue(lines.contains("Region Quiet Lake"));
        assertTrue(lines.contains("  Id: " + lakeId));
    }

    @Test
    void infoSaysSoForAnUnknownName() {
        List<String> lines = run(player, "region", "info", "No", "Such", "Place");

        assertEquals(List.of("No region named No Such Place."), lines);
    }

    @Test
    void consoleInfoShowsEveryWorldWithThatName() {
        List<String> lines = run(console, "region", "info", "Mossy Hill");

        assertEquals(2, count(lines, "Region Mossy Hill"));
        assertTrue(lines.contains("  World: overworld"));
        assertTrue(lines.contains("  World: nether"));
    }

    // ----------------------------------------------------------------- list

    @Test
    void listShowsTenRegionsAPageSortedByName() {
        List<String> lines = run(player, "region", "list");

        assertTrue(lines.get(0).contains("page 1 of 3"));
        assertEquals(10, lines.stream().filter(line -> line.startsWith("  ")).count());
        assertTrue(lines.contains("  Mossy Hill - worldcore:forest"));
        assertTrue(lines.contains("  Plain 09 - worldcore:plains"));
        assertFalse(lines.contains("  Plain 10 - worldcore:plains"));
        assertTrue(lines.contains("Next page: /worldcore region list 2"));
    }

    @Test
    void listShowsTheRequestedPage() {
        List<String> lines = run(player, "region", "list", "3");

        assertTrue(lines.get(0).contains("page 3 of 3"));
        assertTrue(lines.contains("  Plain 20 - worldcore:plains"));
        assertTrue(lines.contains("  Quiet Lake - worldcore:ocean"));
        assertFalse(lines.stream().anyMatch(line -> line.startsWith("Next page")));
    }

    @Test
    void listRejectsBadPages() {
        for (String page : List.of("0", "4", "-1", "two")) {
            List<String> lines = run(player, "region", "list", page);
            assertEquals(1, lines.size(), page);
            assertTrue(lines.get(0).startsWith("Page " + page + " does not exist."), lines.get(0));
        }
    }

    @Test
    void consoleListUsesTheFirstWorld() {
        List<String> lines = run(console, "region", "list");

        assertTrue(lines.get(0).startsWith("Regions in overworld - page 1 of 3"), lines.get(0));
    }

    // ------------------------------------------------------------ permission

    @Test
    void withoutPermissionNothingIsShown() {
        when(player.hasPermission(WorldCoreCommand.VIEW)).thenReturn(false);

        List<String> lines = run(player, "region", "here");

        assertEquals(List.of("You do not have permission to do that."), lines);
        assertFalse(lines.stream().anyMatch(line -> line.startsWith("Region ")));
    }

    @Test
    void unknownArgumentsShowUsage() {
        List<String> lines = run(player, "nonsense");

        assertTrue(lines.get(0).startsWith("Usage:"), lines.get(0));
    }

    // ------------------------------------------------------------ completion

    @Test
    void tabCompletesSubcommandsForAPlayer() {
        assertEquals(List.of("here", "history", "info", "list"), complete(player, "region", ""));
        assertEquals(List.of("region"), complete(player, "reg"));
    }

    @Test
    void tabCompletesSubcommandsForTheConsoleWithoutHere() {
        assertEquals(List.of("history", "info", "list"), complete(console, "region", ""));
    }

    @Test
    void tabCompletesTheRemainingWordsOfARegionName() {
        assertEquals(List.of("Hill"), complete(player, "region", "info", "Mossy", ""));
        assertEquals(List.of("Hill"), complete(player, "region", "info", "Mossy", "H"));
        assertEquals(List.of("Mossy"), complete(player, "region", "info", "mo"));
    }

    @Test
    void tabCompletionOnlyOffersRegionsOfTheSendersWorlds() {
        assertEquals(List.of("Lake"), complete(player, "region", "info", "Quiet", ""));
        assertEquals(List.of(), complete(player, "region", "info", "Em"));
        assertEquals(List.of("Ember"), complete(console, "region", "info", "Em"));
    }

    @Test
    void tabCompletionStopsAtTheLastWordOfAName() {
        assertEquals(List.of(), complete(player, "region", "info", "Mossy", "Hill", "x"));
    }

    @Test
    void tabCompletionIsEmptyWithoutPermission() {
        when(player.hasPermission(WorldCoreCommand.VIEW)).thenReturn(false);

        assertEquals(List.of(), complete(player, "region", ""));
    }

    private List<String> complete(CommandSender sender, String... args) {
        List<String> result = command.onTabComplete(sender, bukkitCommand, "worldcore", args);
        return result == null ? List.of() : result;
    }
}
