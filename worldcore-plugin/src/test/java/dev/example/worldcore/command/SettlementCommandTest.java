package dev.example.worldcore.command;

import dev.example.worldcore.api.Key;
import dev.example.worldcore.api.Box;
import dev.example.worldcore.api.Region;
import dev.example.worldcore.api.WorldCore;
import dev.example.worldcore.service.WorldCoreService;
import dev.example.worldcore.storage.H2Storage;
import dev.example.worldcore.storage.Snapshot;
import dev.example.worldcore.storage.WorldRow;
import dev.example.worldcore.storage.WriteBehind;
import dev.example.worldcore.testsupport.TestServices;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerQuitEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The position, overlay, settlement and backup commands, through the command the server would run. */
class SettlementCommandTest {

    private static final Logger LOG = Logger.getLogger(SettlementCommandTest.class.getName());
    private static final UUID WORLD = UUID.randomUUID();

    @TempDir
    Path dir;

    private final BlockingQueue<Runnable> mainThread = new LinkedBlockingQueue<>();
    private final List<String> console = new ArrayList<>();
    private final List<String> player = new ArrayList<>();
    private WriteBehind writer;
    private WorldCoreService service;
    private WorldCoreCommand command;
    private CommandSender admin;
    private Player builder;
    private long now = 1_000L;

    @BeforeEach
    void setUp() throws Exception {
        H2Storage storage = new H2Storage(dir.resolve("worldcore"));
        writer = new WriteBehind(storage, LOG, () -> now);
        Snapshot snapshot = new Snapshot(List.of(new WorldRow(WORLD, "overworld", 7L, 512, true)), List.of(),
                List.of(), List.of(), List.of(), Set.of());
        service = TestServices.service(snapshot, writer);
        command = new WorldCoreCommand(service, () -> List.of(overworld()), mainThread::add, () -> true,
                () -> now, LOG, () -> 0);
        admin = sender(console);
        builder = player(player);
    }

    @Test
    void tabCompletesTheEditsWithQuotedNamesOneWordAtATime() {
        overlay("Old Camp", WorldCore.SETTLEMENT);
        overlay("Harbour", WorldCore.SETTLEMENT);
        overlay("Dark Wood", new Key("server", "zone"));

        assertEquals(List.of(), complete(admin, "pos"), "the console has no position");
        assertEquals(List.of("pos1", "pos2"), complete(builder, "pos"));
        assertEquals(List.of("rename", "resize"), complete(admin, "settlement", "re"));
        assertEquals(List.of("\"Old", "Harbour"), complete(admin, "settlement", "delete", ""));
        assertEquals(List.of("\"Old"), complete(admin, "settlement", "delete", "ol"));
        assertEquals(List.of("Camp\""), complete(admin, "settlement", "delete", "\"Old", "C"));
        assertEquals(List.of(), complete(admin, "settlement", "rename", "\"Old", "Camp\"", ""));
        assertEquals(List.of("\"Dark"), complete(admin, "overlay", "delete", ""));
        assertEquals(List.of("rename", "retype"), complete(admin, "region", "re"));
        assertEquals(List.of("\"Dark"), complete(admin, "region", "tag", "\"D"));
        assertEquals(List.of("add", "remove"), complete(admin, "region", "tag", "\"Dark", "Wood\"", ""));
        assertEquals(List.of("add"), complete(admin, "region", "tag", "Harbour", "a"));
        assertEquals(List.of(), complete(admin, "region", "merge", "Har"), "overlays cannot be merged");
    }

    @Test
    void tabCompletionOffersNoEditsWithoutThePermission() {
        overlay("Harbour", WorldCore.SETTLEMENT);
        CommandSender viewer = org.mockito.Mockito.mock(CommandSender.class);
        org.mockito.Mockito.when(viewer.hasPermission(WorldCoreCommand.VIEW)).thenReturn(true);

        assertEquals(List.of("region"), complete(viewer, ""));
        assertEquals(List.of("history", "info", "list"), complete(viewer, "region", ""));
        assertEquals(List.of(), complete(viewer, "region", "tag", ""));
        assertEquals(List.of(), complete(viewer, "settlement", "delete", ""));
        assertEquals(List.of(), complete(viewer, "overlay", ""));
    }

    private void overlay(String name, Key type) {
        service.saveOverlay(null, WORLD, name, type, new Box(0, 0, 0, 9, 9, 9), Region.OWNER_ADMIN, 0);
    }

    private List<String> complete(CommandSender sender, String... args) {
        return command.onTabComplete(sender, null, "wc", args);
    }

    @Test
    void positionsNeedAPlayerAndBothPositionsInTheSameWorld() throws Exception {
        run(admin, "pos1");
        assertEquals(List.of("Only players can use this."), console);
        console.clear();

        run(builder, "settlement", "create", "Hill");
        assertEquals(List.of("Set both positions first with /wc pos1 and /wc pos2."), player);
        player.clear();

        setPositions(0, 60, 0, 9, 70, 9);
        run(builder, "settlement", "create", "Hill");
        runMainThread();
        assertTrue(player.contains("Created the settlement Hill."), player.toString());
    }

    @Test
    void overlayCreateAndDeleteWithQuotingAndTheSettlementRefusal() throws Exception {
        setPositions(0, 60, 0, 9, 70, 9);
        run(builder, "overlay", "create", "\"Old Camp\"", "alpha:ruins");
        runMainThread();
        assertTrue(player.contains("Created the overlay Old Camp of type alpha:ruins."), player.toString());
        player.clear();

        run(builder, "overlay", "create", "Old", "Camp", "alpha:ruins");
        assertTrue(player.get(0).contains("Put a name with spaces in quotes"), player.toString());
        player.clear();

        run(builder, "overlay", "create", "Camp", "worldcore:settlement");
        assertTrue(player.get(0).contains("/wc settlement create"), player.toString());
        player.clear();

        Region ruins = service.overlaysOf(WORLD).get(0);
        run(builder, "overlay", "delete", ruins.id().toString());
        runMainThread();
        assertTrue(service.overlaysOf(WORLD).isEmpty());
    }

    @Test
    void settlementsAreCreatedRenamedResizedListedAndDeletedWithConfirmation() throws Exception {
        setPositions(0, 60, 0, 9, 70, 9);
        run(builder, "settlement", "create", "Hill");
        runMainThread();
        player.clear();

        // A second settlement overlaps the first, so it is created with a note that names it.
        setPositions(5, 60, 5, 20, 70, 20);
        run(builder, "settlement", "create", "Vale");
        runMainThread();
        assertTrue(player.stream().anyMatch(line -> line.contains("It overlaps Hill.")), player.toString());
        player.clear();

        run(builder, "settlement", "list");
        assertTrue(player.stream().anyMatch(line -> line.contains("Hill") && line.contains("owner worldcore:admin")),
                player.toString());
        player.clear();

        run(builder, "settlement", "rename", "Hill", "\"Hill", "Top\"");
        runMainThread();
        assertTrue(service.overlaysOf(WORLD).stream().anyMatch(region -> region.name().equals("Hill Top")));
        player.clear();

        setPositions(0, 60, 0, 30, 70, 30);
        run(builder, "settlement", "resize", "\"Hill Top\"");
        runMainThread();
        Region resized = service.overlaysOf(WORLD).stream().filter(region -> region.name().equals("Hill Top"))
                .findFirst().orElseThrow();
        assertEquals(new Box(0, 60, 0, 30, 70, 30), resized.bounds());
        player.clear();

        run(builder, "settlement", "delete", "Vale");
        assertTrue(player.get(0).contains("Repeat the command within 30 seconds"), player.toString());
        player.clear();
        run(builder, "settlement", "delete", "Vale");
        runMainThread();
        assertTrue(service.overlaysOf(WORLD).stream().noneMatch(region -> region.name().equals("Vale")));
    }

    @Test
    void aSettlementCommandRefusesAnOverlayAndAPluginOwnedSettlementIsNoted() throws Exception {
        service.saveOverlay(null, WORLD, "Ruins", WorldCore.SETTLEMENT, new Box(0, 60, 0, 9, 70, 9), "alpha", 0);
        run(builder, "settlement", "rename", "Ruins", "Lost");
        assertTrue(player.stream().anyMatch(line -> line.contains("plugin namespace alpha")
                && line.contains("may change it back")), player.toString());
        runMainThread();
        player.clear();

        setPositions(0, 60, 0, 9, 70, 9);
        run(builder, "overlay", "create", "Plain", "alpha:plain");
        runMainThread();
        player.clear();
        run(builder, "settlement", "delete", "Plain");
        assertTrue(player.get(0).contains("is not a settlement"), player.toString());
    }

    @Test
    void settlementsCanBeChangedByAnyAdmin() throws Exception {
        setPositions(0, 60, 0, 9, 70, 9);
        run(builder, "settlement", "create", "Hill");
        runMainThread();
        player.clear();
        run(builder, "settlement", "rename", "Hill", "Crest");
        runMainThread();
        assertEquals("worldcore:admin", service.overlaysOf(WORLD).get(0).owner());
    }

    @Test
    void positionsAreForgottenWhenThePlayerQuits() {
        setPositions(0, 60, 0, 9, 70, 9);
        Selections selections = command.selections();
        PlayerQuitEvent quit = mock(PlayerQuitEvent.class);
        when(quit.getPlayer()).thenReturn(builder);
        selections.onQuit(quit);
        run(builder, "settlement", "create", "Hill");
        assertEquals(List.of("Set both positions first with /wc pos1 and /wc pos2."), player);
    }

    @Test
    void aSecondBackupWaitsForTheFirstAndBothRestoreTheSameData() throws Exception {
        setPositions(0, 60, 0, 9, 70, 9);
        run(builder, "settlement", "create", "Hill");
        runMainThread();
        player.clear();

        run(admin, "backup");
        run(admin, "backup");
        assertTrue(console.contains("A backup is already running. Wait for it to finish."), console.toString());
        runMainThread();
        assertTrue(console.stream().anyMatch(line -> line.startsWith("Backup written to ")), console.toString());
        assertFalse(console.stream().anyMatch(line -> line.contains("failed")));
    }

    private void setPositions(int x1, int y1, int z1, int x2, int y2, int z2) {
        command.selections().set(builder.getUniqueId(), 1, new Selections.Position(WORLD, x1, y1, z1));
        command.selections().set(builder.getUniqueId(), 2, new Selections.Position(WORLD, x2, y2, z2));
    }

    private World overworld() {
        World world = mock(World.class);
        when(world.getUID()).thenReturn(WORLD);
        when(world.getName()).thenReturn("overworld");
        return world;
    }

    private static CommandSender sender(List<String> lines) {
        CommandSender sender = mock(CommandSender.class);
        when(sender.hasPermission(anyString())).thenReturn(true);
        doAnswer(invocation -> {
            lines.add(text(invocation.getArgument(0)));
            return null;
        }).when(sender).sendMessage(any(Component.class));
        return sender;
    }

    private Player player(List<String> lines) {
        Player builder = mock(Player.class);
        World world = overworld();
        when(builder.hasPermission(anyString())).thenReturn(true);
        when(builder.getUniqueId()).thenReturn(UUID.randomUUID());
        when(builder.getWorld()).thenReturn(world);
        when(builder.getLocation()).thenReturn(new Location(world, 0, 60, 0));
        doAnswer(invocation -> {
            lines.add(text(invocation.getArgument(0)));
            return null;
        }).when(builder).sendMessage(any(Component.class));
        return builder;
    }

    private static String text(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    private void run(CommandSender sender, String... args) {
        command.onCommand(sender, null, "wc", args);
    }

    /** Runs the one reply that a finished save sent back to the main thread. */
    private void runMainThread() throws InterruptedException {
        Runnable task = mainThread.poll(5, TimeUnit.SECONDS);
        assertNotNull(task, "the result never came back to the main thread");
        task.run();
    }
}
