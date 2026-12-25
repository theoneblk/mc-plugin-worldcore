package dev.example.worldcore.service;

import dev.example.worldcore.testing.RecordingActionBar;
import dev.example.worldcore.api.EntryFragment;
import dev.example.worldcore.api.Key;
import dev.example.worldcore.api.Region;
import dev.example.worldcore.api.WorldCore;
import dev.example.worldcore.api.BiomeGroup;
import dev.example.worldcore.geo.Cell;
import dev.example.worldcore.geo.Partition;
import dev.example.worldcore.storage.H2Storage;
import dev.example.worldcore.storage.WriteBehind;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Set;
import java.util.function.Consumer;
import dev.example.worldcore.api.Box;
import dev.example.worldcore.api.StorageException;
import dev.example.worldcore.api.event.SettlementChangeEvent;
import dev.example.worldcore.testsupport.TestServices;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Runs the shared contract against the real service with an H2 database in a temporary folder. */
class WorldCoreServiceContractTest extends WorldCoreContract {

    private static final long SEED = 7L;

    @TempDir
    Path dir;

    private WriteBehind writer;
    private WorldCoreService service;
    private boolean chunksLoaded = true;
    private final List<SettlementChangeEvent> changes = new ArrayList<>();
    private final List<Consumer<SettlementChangeEvent>> listeners = new ArrayList<>();

    @Override
    WorldCore create(LongSupplier clock) {
        try {
            H2Storage storage = new H2Storage(dir.resolve("data").resolve("worldcore"));
            writer = new WriteBehind(storage, Logger.getLogger(WorldCoreServiceContractTest.class.getName()),
                    clock);
            service = new WorldCoreService(storage.loadAll(), writer, clock, (loaded, chunkX, chunkZ) -> chunksLoaded,
                    java.util.logging.Logger.getLogger("test"), new RecordingActionBar(), TestServices.NO_SIDEBAR, TestServices.NO_ATTACKERS, TestServices.NO_CONTAINERS, event -> {
                        changes.add(event);
                        for (Consumer<SettlementChangeEvent> listener : listeners) {
                            listener.accept(event);
                        }
                    });
            return service;
        } catch (StorageException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    Region placeRegion(UUID world, int x, int z) {
        service.registerWorld(world, "world " + world, SEED);
        Cell cell = new Partition(SEED, Partition.DEFAULT_CELL_SIZE).cellAt(x, z);
        return service.materialise(world, cell, BiomeGroup.FOREST);
    }

    @Override
    void setTag(UUID region, Key tag, boolean present) {
        service.setTag(region, tag, present);
    }

    @Override
    Region placeOverlay(UUID world, Key type, String name, Box box, String owner, int priority) {
        return service.saveOverlay(null, world, name, type, box, owner, priority);
    }

    @Override
    void setWorldActive(UUID world, boolean active) {
        if (active) {
            service.registerWorld(world, "world " + world, SEED);
        } else {
            service.deactivateWorldsExcept(Set.of());
        }
    }

    @Override
    List<SettlementChangeEvent> settlementChanges() {
        return List.copyOf(changes);
    }

    @Override
    void onSettlementChange(Consumer<SettlementChangeEvent> listener) {
        listeners.add(listener);
    }

    @Override
    void setChunksLoaded(boolean loaded) {
        chunksLoaded = loaded;
    }

    @Override
    void pluginDisabled(Plugin plugin) {
        service.pluginDisabled(plugin);
    }

    @Override
    Map<Key, EntryFragment> fragments() {
        return service.fragments();
    }

    @AfterEach
    void closeWriter() {
        if (writer != null) {
            assertEquals(List.of(), writer.close(Duration.ofSeconds(10)));
        }
    }
}
