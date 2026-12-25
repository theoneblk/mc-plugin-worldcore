package dev.example.worldcore.command;

import dev.example.worldcore.api.Key;
import dev.example.worldcore.geo.Cell;
import dev.example.worldcore.geo.Partition;
import dev.example.worldcore.service.WorldCoreService;
import dev.example.worldcore.storage.Batch;
import dev.example.worldcore.storage.ConditionId;
import dev.example.worldcore.storage.ConditionRow;
import dev.example.worldcore.storage.HistoryRow;
import dev.example.worldcore.storage.PropertyId;
import dev.example.worldcore.storage.PropertyRow;
import dev.example.worldcore.storage.RegionRow;
import dev.example.worldcore.storage.Snapshot;
import dev.example.worldcore.storage.Storage;
import dev.example.worldcore.storage.WorldRow;
import dev.example.worldcore.storage.WriteBehind;
import dev.example.worldcore.testing.RecordingActionBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import dev.example.worldcore.api.Box;
import dev.example.worldcore.api.Region;
import dev.example.worldcore.api.StorageException;
import dev.example.worldcore.api.WorldCore;
import dev.example.worldcore.api.event.SettlementChangeEvent;
import dev.example.worldcore.testsupport.TestServices;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminCommandTest {

    private static final int CELL = Partition.DEFAULT_CELL_SIZE;
    private static final Logger LOG = Logger.getLogger(AdminCommandTest.class.getName());

    private final UUID worldId = UUID.randomUUID();
    private final UUID hillId = UUID.randomUUID();
    private final BlockingQueue<Runnable> mainThread = new LinkedBlockingQueue<>();
    private final FakeStorage storage = new FakeStorage();
    private final List<String> console = new CopyOnWriteArrayList<>();
    private final List<SettlementChangeEvent> settlementEvents = new CopyOnWriteArrayList<>();
    private long now = 1_000_000L;
    private boolean enabled = true;
    private WriteBehind writer;
    private WorldCoreService service;
    private WorldCoreCommand command;
    private CommandSender admin;
    private CommandSender denied;

    @BeforeEach
    void setUp() {
        Cell hill = new Partition(7L, CELL).cellAt(40, 40);
        Snapshot snapshot = new Snapshot(
                List.of(new WorldRow(worldId, "overworld", 7L, CELL, true)),
                List.of(new RegionRow(hillId, worldId, hill.x(), hill.z(), "Mossy Hill", "worldcore:forest",
                        "worldcore", 1L, null)),
                List.of(new PropertyRow(new PropertyId(hillId, "gamma", "note"), "STRING", "x", 1L)),
                List.of(new ConditionRow(new ConditionId(hillId, "gamma", "rule"), "yes", 1L)),
                List.of(),
                Set.of("gamma"));
        writer = new WriteBehind(storage, LOG, () -> now);
        service = new WorldCoreService(snapshot, writer, () -> now, (loaded, chunkX, chunkZ) -> true, LOG,
                new RecordingActionBar(), TestServices.NO_SIDEBAR, TestServices.NO_ATTACKERS, TestServices.NO_CONTAINERS, settlementEvents::add);
        command = new WorldCoreCommand(service, () -> List.of(overworld()), mainThread::add, () -> enabled,
                () -> now, LOG, () -> 0);
        admin = sender(console, true);
        denied = sender(new ArrayList<>(), false);
    }

    @Test
    void purgeRemovesTheOverlaysOfTheNamespaceAndFiresTheSettlementEvent() throws Exception {
        Region camp = service.saveOverlay(null, worldId, "Camp", WorldCore.SETTLEMENT,
                new Box(0, -64, 0, 9, 319, 9), "gamma", 0);
        run(admin, "namespace", "purge", "gamma");
        assertTrue(contains(console, "would delete 1 property, 1 condition(s), 1 overlay(s)"), console.toString());
        console.clear();
        run(admin, "namespace", "purge", "gamma");
        runMainThread();

        assertEquals(List.of("Purged gamma: 1 property, 1 condition(s), 1 overlay(s) and 2 history row(s), saved."),
                console);
        assertTrue(service.region(camp.id()).isEmpty());
        assertEquals(0, service.namespaceUsage("gamma").overlays());
        SettlementChangeEvent removed = settlementEvents.get(settlementEvents.size() - 1);
        assertEquals(Optional.of(camp), removed.getBefore());
        assertTrue(removed.getAfter().isEmpty());
    }

    private World overworld() {
        World world = mock(World.class);
        when(world.getUID()).thenReturn(worldId);
        when(world.getName()).thenReturn("overworld");
        return world;
    }

    /** A sender that records every message it is sent, and holds every permission if {@code all} is set. */
    private static CommandSender sender(List<String> lines, boolean all) {
        CommandSender sender = mock(CommandSender.class);
        when(sender.hasPermission(anyString())).thenReturn(all);
        doAnswer(invocation -> {
            lines.add(text(invocation.getArgument(0)));
            return null;
        }).when(sender).sendMessage(any(Component.class));
        return sender;
    }

    private static Player player(List<String> lines, boolean all, PersistentDataContainer data) {
        Player player = mock(Player.class);
        when(player.hasPermission(anyString())).thenReturn(all);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getPersistentDataContainer()).thenReturn(data);
        doAnswer(invocation -> {
            lines.add(text(invocation.getArgument(0)));
            return null;
        }).when(player).sendMessage(any(Component.class));
        return player;
    }

    private static String text(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    private void run(CommandSender sender, String... args) {
        command.onCommand(sender, null, "wc", args);
    }

    private List<String> complete(CommandSender sender, String... args) {
        return command.onTabComplete(sender, null, "wc", args).stream().sorted().toList();
    }

    /** Runs the one task that a result sent back to the main thread queued. */
    private void runMainThread() throws InterruptedException {
        Runnable task = mainThread.poll(5, TimeUnit.SECONDS);
        assertNotNull(task, "the result never came back to the main thread");
        task.run();
    }

    private static boolean contains(List<String> lines, String text) {
        return lines.stream().anyMatch(line -> line.contains(text));
    }

    /** Claims a namespace for a plugin that is enabled, so that the namespace is active. */
    private void activePlugin(String name) {
        Plugin plugin = mock(Plugin.class);
        when(plugin.getName()).thenReturn(name);
        when(plugin.isEnabled()).thenReturn(true);
        service.claim(plugin);
    }

    // ------------------------------------------------------------ permissions

    @Test
    void everySubcommandSaysNoWithoutItsPermission() {
        List<String> lines = new ArrayList<>();
        CommandSender none = sender(lines, false);
        run(none, "region", "history", "Mossy", "Hill");
        run(none, "status");
        run(none, "namespace", "list");
        run(none, "namespace", "purge", "gamma");
        run(none, "notices", "on");
        assertEquals(5, lines.size());
        assertTrue(lines.stream().allMatch(line -> line.equals(
                "You do not have permission to do that.")));
    }

    @Test
    void statusAndNamespaceNeedTheAdminPermissionButRegionHistoryOnlyTheViewPermission() throws InterruptedException {
        List<String> lines = new ArrayList<>();
        CommandSender viewer = sender(lines, false);
        when(viewer.hasPermission(WorldCoreCommand.VIEW)).thenReturn(true);
        run(viewer, "status");
        assertEquals(List.of("You do not have permission to do that."), lines);

        lines.clear();
        run(viewer, "region", "history", "Mossy", "Hill");
        runMainThread();
        assertEquals(List.of("No history for Mossy Hill."), lines);
    }

    @Test
    void statusShowsSavingWorldsAndNamespaces() {
        activePlugin("Alpha");
        run(admin, "status");

        assertTrue(contains(console, "Saving: working"));
        assertTrue(contains(console, "Unsaved changes: 0"));
        assertTrue(contains(console, "Active worlds: 1"));
        assertTrue(contains(console, "overworld: 1 region(s)"));
        assertTrue(contains(console, "alpha: active"));
        assertTrue(contains(console, "gamma: orphaned"));
        assertTrue(contains(console, "worldcore: active"));
    }

    @Test
    void aFailingStorageShowsItsErrorInStatusUntilItRecovers() throws Exception {
        storage.failWrites = true;
        service.setTag(hillId, new Key("worldcore", "wild"), true);
        assertThrows(ExecutionException.class, () -> writer.flush().get());
        run(admin, "status");
        assertTrue(contains(console, "Saving: failing: disk full"), "status should show the error");
        assertTrue(contains(console, "Unsaved changes: 1"));

        console.clear();
        storage.failWrites = false;
        writer.flush().get();
        run(admin, "status");
        assertTrue(contains(console, "Saving: working"));
        assertFalse(contains(console, "disk full"));
        assertTrue(contains(console, "Unsaved changes: 0"));
    }

    // ------------------------------------------------------------ region history

    @Test
    void historyShowsTheRowsNewestFirstWithTheTimeTypeAndDetail() throws Exception {
        storage.rows.add(new HistoryRow(hillId, "worldcore:region_created", 1_700_000_000_000L,
                "Mossy Hill", "worldcore:k1"));
        run(admin, "region", "history", "Mossy", "Hill");
        runMainThread();

        assertEquals("History of Mossy Hill", console.get(0));
        assertTrue(console.get(1).matches("  \\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}  worldcore:region_created  Mossy Hill"),
                console.get(1));
        assertEquals(20, storage.lastLimit);
    }

    @Test
    void historyWithNoRowsSaysSo() throws Exception {
        run(admin, "region", "history", "Mossy", "Hill");
        runMainThread();

        assertEquals(List.of("No history for Mossy Hill."), console);
    }

    @Test
    void aFailedHistoryReadShowsTheCauseAndIsLogged() throws Exception {
        storage.failHistory = true;
        run(admin, "region", "history", "Mossy", "Hill");
        runMainThread();

        assertTrue(contains(console, "Could not read the history of Mossy Hill: disk gone"), console.toString());
    }

    @Test
    void aHistoryReadThatFinishesAfterDisableDoesNothing() throws Exception {
        run(admin, "region", "history", "Mossy", "Hill");
        enabled = false;
        runMainThread();

        assertTrue(console.isEmpty());
    }

    @Test
    void historyForAnUnknownRegionSaysSo() {
        run(admin, "region", "history", "Nowhere");

        assertEquals(List.of("No region named Nowhere."), console);
        assertEquals(0, storage.lastLimit);
    }

    // ------------------------------------------------------------ namespaces

    @Test
    void namespaceListShowsActiveAndOrphanedNamespaces() {
        activePlugin("Alpha");
        run(admin, "namespace", "list");

        assertEquals(List.of("alpha: active", "gamma: orphaned", "worldcore: active"), console);
    }

    @Test
    void purgeFirstCallSaysWhatWouldBeDeletedAndDeletesNothing() {
        run(admin, "namespace", "purge", "gamma");

        assertTrue(contains(console, "Purging gamma would delete 1 property, 1 condition(s), 0 overlay(s) and its history."));
        assertTrue(contains(console, "again within 30 seconds to confirm."));
        assertTrue(storage.deletedNamespaces.isEmpty());
        assertTrue(service.namespaces().stream().anyMatch(namespace -> namespace.name().equals("gamma")));
    }

    @Test
    void purgeConfirmedByTheSameSenderRemovesTheNamespaceAndSaysSo() throws Exception {
        run(admin, "namespace", "purge", "gamma");
        console.clear();
        run(admin, "namespace", "purge", "gamma");
        runMainThread();

        assertEquals(List.of("Purged gamma: 1 property, 1 condition(s), 0 overlay(s) and 2 history row(s), saved."),
                console);
        assertEquals(List.of("gamma"), storage.deletedNamespaces);
        assertFalse(service.namespaces().stream().anyMatch(namespace -> namespace.name().equals("gamma")));
        assertEquals(0, service.namespaceUsage("gamma").properties());
    }

    @Test
    void aPurgeThatFailsToSaveReportsTheCause() throws Exception {
        storage.failDeletes = true;
        run(admin, "namespace", "purge", "gamma");
        console.clear();
        run(admin, "namespace", "purge", "gamma");
        runMainThread();

        assertTrue(contains(console, "Purge of gamma failed: delete refused"), console.toString());
        assertFalse(contains(console, "Purged gamma:"));
    }

    @Test
    void anExpiredConfirmationStartsAgain() {
        run(admin, "namespace", "purge", "gamma");
        console.clear();
        now += 30_001L;
        run(admin, "namespace", "purge", "gamma");

        assertTrue(contains(console, "expired"));
        assertTrue(contains(console, "again within 30 seconds to confirm."));
        assertTrue(storage.deletedNamespaces.isEmpty());
    }

    @Test
    void aConfirmationExactlyAtThirtySecondsStillCounts() throws Exception {
        run(admin, "namespace", "purge", "gamma");
        now += 30_000L;
        console.clear();
        run(admin, "namespace", "purge", "gamma");
        runMainThread();

        assertTrue(contains(console, "Purged gamma"));
    }

    @Test
    void aDifferentSenderCannotConfirmAPurge() {
        List<String> other = new ArrayList<>();
        CommandSender second = sender(other, true);
        run(admin, "namespace", "purge", "gamma");
        run(second, "namespace", "purge", "gamma");

        assertTrue(contains(other, "would delete"), other.toString());
        assertFalse(contains(other, "Purged"));
        assertTrue(storage.deletedNamespaces.isEmpty());
    }

    @Test
    void anActiveNamespaceCannotBePurged() {
        activePlugin("Alpha");
        run(admin, "namespace", "purge", "alpha");
        run(admin, "namespace", "purge", "alpha");

        assertTrue(contains(console, "held by an enabled plugin and cannot be purged"));
        assertFalse(contains(console, "would delete"));
    }

    @Test
    void anUnknownNamespaceCannotBePurged() {
        run(admin, "namespace", "purge", "nobody");

        assertEquals(List.of("No namespace named nobody is known."), console);
    }

    @Test
    void theWorldcoreNamespaceIsNeverOrphanedAndNeverPurged() {
        run(admin, "namespace", "purge", "worldcore");

        assertTrue(contains(console, "cannot be purged"));
        assertFalse(contains(console, "orphaned"));
        assertTrue(service.namespaces().stream()
                .anyMatch(namespace -> namespace.name().equals("worldcore") && namespace.active()));
    }

    @Test
    void namespaceWithNoSubcommandShowsUsage() {
        run(admin, "namespace");

        assertEquals(List.of("Usage: /worldcore namespace list | purge <namespace>"), console);
    }

    // ------------------------------------------------------------ notices

    @Test
    void noticesOnAndOffWriteTheOptOutKeyForAPlayer() {
        PersistentDataContainer data = mock(PersistentDataContainer.class);
        Player player = player(new ArrayList<>(), true, data);
        run(player, "notices", "off");
        verify(data).set(any(), any(), any());
        run(player, "notices", "on");
        verify(data).remove(any(NamespacedKey.class));
    }

    @Test
    void noticesIsForPlayersOnly() {
        run(admin, "notices", "on");

        assertEquals(List.of("Only players can use this."), console);
    }

    @Test
    void noticesWithAWrongArgumentShowsUsageAndChangesNothing() {
        PersistentDataContainer data = mock(PersistentDataContainer.class);
        List<String> lines = new ArrayList<>();
        Player player = player(lines, true, data);
        run(player, "notices", "maybe");

        assertEquals(List.of("Usage: /worldcore notices <on|off>"), lines);
        verify(data, never()).set(any(), any(), any());
        verify(data, never()).remove(any(NamespacedKey.class));
    }

    // ------------------------------------------------------------ tab completion

    @Test
    void tabOffersOnlyTheRootsTheSenderMayUse() {
        assertEquals(List.of("backup", "namespace", "overlay", "region", "settlement", "status"),
                complete(admin, ""));
        assertEquals(List.of(), complete(denied, ""));
        assertEquals(List.of("status"), complete(admin, "st"));
    }

    @Test
    void tabOffersOrphanedNamespacesForPurgeButNotActiveOnesOrWorldcore() {
        activePlugin("Alpha");
        assertEquals(List.of("list", "purge"), complete(admin, "namespace", ""));
        assertEquals(List.of("purge"), complete(admin, "namespace", "p"));
        assertEquals(List.of("gamma"), complete(admin, "namespace", "purge", ""));
        assertEquals(List.of(), complete(admin, "namespace", "purge", "al"));
        assertEquals(List.of(), complete(denied, "namespace", ""));
        assertEquals(List.of(), complete(denied, "namespace", "purge", ""));
    }

    @Test
    void tabOffersTheNoticesWordsOnlyToAPlayerWhoMayUseThem() {
        Player player = player(new ArrayList<>(), true, mock(PersistentDataContainer.class));
        assertEquals(List.of("off", "on"), complete(player, "notices", ""));
        assertEquals(List.of(), complete(admin, "notices", ""));
        assertEquals(List.of("notices"), complete(player, "not"));
    }

    @Test
    void tabOffersTheRegionSubcommandsAndNamesIncludingHistory() {
        assertEquals(List.of("history", "info", "list", "merge", "rename", "retype", "tag"),
                complete(admin, "region", ""));
        assertEquals(List.of("Hill"), complete(admin, "region", "history", "Mossy", ""));
        assertEquals(List.of(), complete(denied, "region", ""));
    }

    // ------------------------------------------------------------ fake storage

    /** A storage that keeps history in a list and can be told to fail. */
    private static final class FakeStorage implements Storage {

        final List<HistoryRow> rows = new ArrayList<>();
        final List<String> deletedNamespaces = new CopyOnWriteArrayList<>();
        volatile boolean failWrites;
        volatile boolean failHistory;
        volatile boolean failDeletes;
        volatile int lastLimit;

        @Override
        public Snapshot loadAll() {
            return new Snapshot(List.of(), List.of(), List.of(), List.of(), List.of(), Set.of());
        }

        @Override
        public void write(Batch batch) throws StorageException {
            if (failWrites) {
                throw new StorageException("disk full", new IOException("disk full"));
            }
        }

        @Override
        public List<HistoryRow> history(Collection<UUID> targets, int limit) throws StorageException {
            if (failHistory) {
                throw new StorageException("disk gone", new IOException("disk gone"));
            }
            lastLimit = limit;
            return List.copyOf(rows);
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
            if (failDeletes) {
                throw new StorageException("delete refused", new IOException("delete refused"));
            }
            deletedNamespaces.add(namespace);
            return 2;
        }

        @Override
        public void close() {
        }
    }
}
