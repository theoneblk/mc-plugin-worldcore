package dev.example.worldcore.service;

import dev.example.worldcore.api.BackupPart;
import dev.example.worldcore.api.Box;
import dev.example.worldcore.api.Region;
import dev.example.worldcore.api.WorldCore;
import dev.example.worldcore.api.BiomeGroup;
import dev.example.worldcore.geo.Cell;
import dev.example.worldcore.geo.Partition;
import dev.example.worldcore.storage.H2Storage;
import dev.example.worldcore.storage.WriteBehind;
import dev.example.worldcore.testsupport.TestServices;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A backup, restored into a new folder, holds the same regions, overlays, merged records and ignored villages. */
class BackupRestoreTest {

    private static final long SEED = 4_242L;
    private static final Logger LOG = Logger.getLogger(BackupRestoreTest.class.getName());

    @TempDir
    Path dir;

    @Test
    void aRestoredBackupHasTheSameDataAsTheLiveDatabase() throws Exception {
        UUID world = UUID.randomUUID();
        Partition partition = new Partition(SEED, Partition.DEFAULT_CELL_SIZE);
        H2Storage live = new H2Storage(dir.resolve("live").resolve("worldcore"));
        WriteBehind writer = new WriteBehind(live, LOG, System::currentTimeMillis);
        WorldCoreService service = TestServices.service(live.loadAll(), writer);
        service.registerWorld(world, "overworld", SEED);

        Region origin = service.materialise(world, partition.cellAt(0, 0), BiomeGroup.FOREST);
        service.renameBase(origin.id(), "Origin");
        Region other = null;
        Cell otherCell = null;
        for (int x = -1024; x <= 1024 && other == null; x += 128) {
            for (int z = -1024; z <= 1024 && other == null; z += 128) {
                Cell cell = partition.cellAt(x, z);
                if (service.hasRegion(world, cell)) {
                    continue;
                }
                Region candidate = service.materialise(world, cell, BiomeGroup.FOREST);
                try {
                    service.checkMerge(origin.id(), candidate.id());
                    other = candidate;
                    otherCell = cell;
                } catch (IllegalArgumentException notTouching) {
                    service.renameBase(candidate.id(), "Spare " + x + " " + z);
                }
            }
        }
        assertTrue(other != null, "a touching cell is needed");
        int blockX = otherCell.x() * Partition.DEFAULT_CELL_SIZE + Partition.DEFAULT_CELL_SIZE / 2;
        int blockZ = otherCell.z() * Partition.DEFAULT_CELL_SIZE + Partition.DEFAULT_CELL_SIZE / 2;
        service.renameBase(other.id(), "Joined");
        service.mergeBase(origin.id(), other.id());
        Region camp = service.saveOverlay(null, world, "Camp", WorldCore.SETTLEMENT,
                new Box(-20, -64, -20, 99, 319, 99), Region.OWNER_WORLDCORE, 0);
        service.ignoreStructure(world, 3, -2);
        service.save().get(10, TimeUnit.SECONDS);

        List<String> liveNames = names(service.baseRegions(world));
        service.playerSeen(world, "Alex");
        Path backup = service.backup().get(10, TimeUnit.SECONDS).resolve("WorldCore.zip");
        writer.close(java.time.Duration.ofSeconds(5));

        Path restoredFolder = Files.createDirectory(dir.resolve("restored"));
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(backup))) {
            assertEquals("worldcore.mv.db", zip.getNextEntry().getName());
            Files.copy(zip, restoredFolder.resolve("worldcore.mv.db"));
        }
        H2Storage restored = new H2Storage(restoredFolder.resolve("worldcore"));
        WorldCoreService copy = TestServices.service(restored.loadAll(), new WriteBehind(restored, LOG,
                System::currentTimeMillis));

        assertEquals(liveNames, names(copy.baseRegions(world)));
        assertFalse(names(copy.baseRegions(world)).contains("Joined"));
        assertEquals(origin.id(), copy.region(other.id()).orElseThrow().id());
        assertEquals(origin.id(), copy.baseRegion(world, blockX, blockZ).orElseThrow().id());
        assertEquals(List.of(camp.id()), copy.overlaysOf(world).stream().map(Region::id).toList());
        assertTrue(copy.isStructureIgnored(world, 3, -2));
        assertFalse(copy.isStructureIgnored(world, 4, -2));
        assertEquals(world, copy.playerId("alex").orElseThrow());
        restored.close();
    }

    private static Plugin plugin(String name, boolean enabled) {
        Plugin plugin = mock(Plugin.class);
        when(plugin.getName()).thenReturn(name);
        when(plugin.isEnabled()).thenReturn(enabled);
        return plugin;
    }

    private static BackupPart writing(String text) {
        return file -> CompletableFuture.runAsync(() -> {
            try {
                Files.writeString(file, text);
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
    }

    private List<String> filesIn(Path folder) throws Exception {
        try (var files = Files.list(folder)) {
            return files.map(file -> file.getFileName().toString()).sorted().toList();
        }
    }

    @Test
    void aBackupHasEveryEnabledPluginAndIsAllOrNothing() throws Exception {
        H2Storage storage = new H2Storage(dir.resolve("data").resolve("worldcore"));
        WriteBehind writer = new WriteBehind(storage, LOG, System::currentTimeMillis);
        WorldCoreService service = TestServices.service(storage.loadAll(), writer);
        service.includeInBackup(plugin("Alpha", true), writing("old"));
        service.includeInBackup(plugin("Alpha", true), writing("alpha"));
        service.includeInBackup(plugin("Gone", false), writing("gone"));

        Path folder = service.backup().get(10, TimeUnit.SECONDS);
        assertEquals(dir.resolve("backups").toAbsolutePath(), folder.getParent(), "beside the data folder");
        assertEquals(List.of("Alpha.zip", "WorldCore.zip"), filesIn(folder));
        assertEquals("alpha", Files.readString(folder.resolve("Alpha.zip")));

        service.includeInBackup(plugin("Beta", true),
                file -> CompletableFuture.failedFuture(new IllegalStateException("disk full")));
        service.includeInBackup(plugin("Delta", true), file -> {
            throw new IllegalStateException("not ready");
        });
        ExecutionException failed = assertThrows(ExecutionException.class,
                () -> service.backup().get(10, TimeUnit.SECONDS));
        assertEquals("Beta: disk full; Delta: not ready", failed.getCause().getMessage());
        assertEquals(List.of(folder.getFileName().toString()), filesIn(folder.getParent()), "nothing half done");
        writer.close(java.time.Duration.ofSeconds(5));
    }

    private static List<String> names(java.util.Collection<Region> regions) {
        return regions.stream().map(Region::name).toList();
    }
}
