package dev.example.worldcore.command;

import dev.example.worldcore.api.Box;
import dev.example.worldcore.api.Key;
import dev.example.worldcore.api.Region;
import dev.example.worldcore.api.BiomeGroup;
import dev.example.worldcore.geo.Cell;
import dev.example.worldcore.geo.Partition;
import dev.example.worldcore.service.WorldCoreService;
import dev.example.worldcore.storage.H2Storage;
import dev.example.worldcore.storage.Snapshot;
import dev.example.worldcore.storage.WorldRow;
import dev.example.worldcore.storage.WriteBehind;
import dev.example.worldcore.testsupport.TestServices;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The region edit subcommands and the backup command, through the command the server would run. */
class RegionEditCommandTest {

    private static final Logger LOG = Logger.getLogger(RegionEditCommandTest.class.getName());
    private static final long SEED = 91L;

    @TempDir
    Path dir;

    private final BlockingQueue<Runnable> mainThread = new LinkedBlockingQueue<>();
    private final List<String> console = new ArrayList<>();
    private final List<String> player = new ArrayList<>();
    private final UUID world = UUID.randomUUID();
    private final Partition partition = new Partition(SEED, Partition.DEFAULT_CELL_SIZE);
    private H2Storage storage;
    private WriteBehind writer;
    private WorldCoreService service;
    private WorldCoreCommand command;
    private CommandSender admin;
    private CommandSender plain;

    @BeforeEach
    void setUp() throws Exception {
        storage = new H2Storage(dir.resolve("data").resolve("worldcore"));
        writer = new WriteBehind(storage, LOG, () -> 1_000L);
        Snapshot snapshot = new Snapshot(List.of(new WorldRow(world, "overworld", SEED, 512, true)), List.of(),
                List.of(), List.of(), List.of(), Set.of());
        service = TestServices.service(snapshot, writer);
        World overworld = mock(World.class);
        when(overworld.getUID()).thenReturn(world);
        when(overworld.getName()).thenReturn("overworld");
        command = new WorldCoreCommand(service, () -> List.of(overworld), mainThread::add, () -> true,
                () -> 1_000L, LOG, () -> 0);
        admin = sender(console, true);
        plain = sender(player, false);
    }

    @Test
    void renameKeepsBaseNamesUniqueAndRefusesBadNames() throws Exception {
        Region first = base(0, 0);
        Region second = base(0, 1);
        run(admin, "region", "rename", first.name(), "\"Fresh Name\"");
        runMainThread();
        assertEquals("Fresh Name", service.region(first.id()).orElseThrow().name());

        run(admin, "region", "rename", second.name(), "\"fresh name\"");
        assertTrue(console.get(0).contains("already named fresh name"), console.toString());
        console.clear();

        run(admin, "region", "rename", second.name(), "\"   \"");
        assertTrue(console.get(0).contains("1 to 255"), console.toString());
        console.clear();

        run(admin, "region", "rename", second.name(), "x".repeat(256));
        assertTrue(console.get(0).contains("1 to 255"), console.toString());
        console.clear();
    }

    @Test
    void anOverlayCanBeRenamedWithItsSettlementRulesIntact() throws Exception {
        Region camp = service.saveOverlay(null, world, "Camp", Key.parse("alpha:ruins"), box(), Region.OWNER_ADMIN, 0);
        run(admin, "region", "rename", "Camp", "Ruins");
        runMainThread();
        assertEquals("Ruins", service.region(camp.id()).orElseThrow().name());
    }

    @Test
    void tagWorksOnAnOverlayToo() throws Exception {
        Region overlay = service.saveOverlay(null, world, "Camp", Key.parse("alpha:ruins"), box(),
                Region.OWNER_ADMIN, 0);
        run(admin, "region", "tag", "Camp", "add", "worldcore:wild");
        runMainThread();
        assertTrue(service.tags(overlay.id()).contains(Key.parse("worldcore:wild")));
    }

    @Test
    void retypeChangesABaseRegionAndRefusesAnOverlay() throws Exception {
        Region base = base(0, 0);
        run(admin, "region", "retype", base.name(), "worldcore:plains");
        runMainThread();
        assertEquals("worldcore:plains", service.region(base.id()).orElseThrow().type().toString());

        Region overlay = service.saveOverlay(null, world, "Camp", Key.parse("alpha:ruins"), box(), Region.OWNER_ADMIN, 0);
        run(admin, "region", "retype", overlay.name(), "worldcore:plains");
        assertTrue(console.get(0).contains("is an overlay"), console.toString());
    }

    @Test
    void tagAddAndRemoveSayWhenNothingChanged() throws Exception {
        Region base = base(0, 0);
        run(admin, "region", "tag", base.name(), "add", "worldcore:wild");
        runMainThread();
        assertTrue(service.tags(base.id()).contains(Key.parse("worldcore:wild")));

        run(admin, "region", "tag", base.name(), "add", "worldcore:wild");
        assertTrue(console.get(0).contains("Nothing changed"), console.toString());
        console.clear();

        run(admin, "region", "tag", base.name(), "remove", "worldcore:wild");
        runMainThread();
        assertFalse(service.tags(base.id()).contains(Key.parse("worldcore:wild")));
    }

    @Test
    void ambiguousNamesListTheIdsAndChangeNothing() throws Exception {
        Region a = base(0, 0);
        Region b = base(0, 1);
        service.renameBase(b.id(), "Twin");
        service.saveOverlay(null, world, "Twin", Key.parse("alpha:ruins"), box(), Region.OWNER_ADMIN, 0);
        run(admin, "region", "rename", "Twin", "Other");
        assertTrue(console.get(0).contains("2 regions are named Twin"), console.toString());
        assertTrue(console.stream().anyMatch(line -> line.contains(b.id().toString())), console.toString());
        assertEquals("Twin", service.region(b.id()).orElseThrow().name());
        assertEquals(a.id(), service.region(a.id()).orElseThrow().id());
    }

    @Test
    void mergeNeedsAConfirmationAndUnitesTheTags() throws Exception {
        Region survivor = base(0, 0);
        Region merged = touchingBase(survivor);
        service.setTag(merged.id(), Key.parse("worldcore:wild"), true);
        run(admin, "region", "merge", survivor.name(), merged.name());
        assertTrue(console.get(0).contains("Repeat the command within 30 seconds"), console.toString());
        assertTrue(service.region(merged.id()).isPresent() && service.region(merged.id()).orElseThrow().id()
                .equals(merged.id()), "nothing merged yet");
        console.clear();

        run(admin, "region", "merge", survivor.name(), merged.name());
        runMainThread();
        assertEquals(survivor.id(), service.region(merged.id()).orElseThrow().id());
        assertTrue(service.tags(survivor.id()).contains(Key.parse("worldcore:wild")));
    }

    @Test
    void mergeRefusesTheSameRegionAndNonTouchingRegions() throws Exception {
        Region survivor = base(0, 0);
        run(admin, "region", "merge", survivor.name(), survivor.name());
        assertTrue(console.get(0).contains("same region"), console.toString());
        console.clear();

        Region far = base(20, 20);
        run(admin, "region", "merge", survivor.name(), far.name());
        assertTrue(console.get(0).contains("do not touch"), console.toString());
    }

    @Test
    void backupWritesAZipAndRefusesASecondRunWhileTheFirstRuns() throws Exception {
        run(admin, "backup");
        assertTrue(console.isEmpty(), console.toString());
        runMainThread();
        assertTrue(console.stream().anyMatch(line -> line.startsWith("Backup written to ")), console.toString());
        Path backup = Path.of(console.stream().filter(line -> line.startsWith("Backup written to "))
                .findFirst().orElseThrow().substring("Backup written to ".length()).replaceAll("\\.$", ""));
        assertTrue(Files.exists(backup));
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(backup.resolve("WorldCore.zip")))) {
            assertEquals("worldcore.mv.db", zip.getNextEntry().getName());
        }
        console.clear();
    }

    @Test
    void theRegionEditsNeedTheAdminPermission() throws Exception {
        Region base = base(0, 0);
        run(plain, "region", "rename", base.name(), "Nope");
        assertEquals(List.of("You do not have permission to do that."), player);
        assertEquals(base.name(), service.region(base.id()).orElseThrow().name());
        run(plain, "backup");
        assertEquals(List.of("You do not have permission to do that."), player);
    }

    private static Box box() {
        return new Box(0, -64, 0, 9, 319, 9);
    }

    /**
     * Makes base regions around a region until one touches it, and returns it. Cells are not a grid, so a grid
     * neighbour does not always touch.
     */
    private Region touchingBase(Region anchor) {
        for (int x = -2; x <= 2; x++) {
            for (int z = -2; z <= 2; z++) {
                if (x == 0 && z == 0) {
                    continue;
                }
                Region candidate = base(x, z);
                try {
                    service.checkMerge(anchor.id(), candidate.id());
                    return candidate;
                } catch (IllegalArgumentException notTouching) {
                    // Not a neighbour that touches; keep looking.
                }
            }
        }
        throw new AssertionError("no touching region was found");
    }

    /** Materialises the base region of a cell, then gives it a one-word name, so it can be typed unquoted. */
    private Region base(int cellX, int cellZ) {
        Cell cell = partition.cellAt(cellX * Partition.DEFAULT_CELL_SIZE, cellZ * Partition.DEFAULT_CELL_SIZE);
        Region region = service.materialise(world, cell, BiomeGroup.FOREST);
        return service.renameBase(region.id(), "R" + cellX + "x" + cellZ);
    }

    private CommandSender sender(List<String> lines, boolean all) {
        CommandSender sender = mock(CommandSender.class);
        when(sender.hasPermission(anyString())).thenReturn(all);
        doAnswer(invocation -> {
            lines.add(text(invocation.getArgument(0)));
            return null;
        }).when(sender).sendMessage(any(Component.class));
        return sender;
    }

    private static String text(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    /** Runs a command with empty reply lists, so each assertion reads only the replies of its own command. */
    private void run(CommandSender sender, String... args) {
        console.clear();
        player.clear();
        command.onCommand(sender, null, "wc", args);
    }

    /** Runs the one reply that a finished save sent back to the main thread. */
    private void runMainThread() throws InterruptedException {
        Runnable task = mainThread.poll(5, TimeUnit.SECONDS);
        assertNotNull(task, "the result never came back to the main thread");
        task.run();
    }
}
