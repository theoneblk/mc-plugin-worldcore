package dev.example.worldcore.testsupport;

import dev.example.worldcore.api.Attackers;
import dev.example.worldcore.api.Containers;
import dev.example.worldcore.api.Key;
import dev.example.worldcore.api.StorageException;
import dev.example.worldcore.api.sidebar.Sidebar;
import dev.example.worldcore.testing.RecordingActionBar;
import dev.example.worldcore.service.WorldCoreService;
import dev.example.worldcore.storage.Snapshot;
import dev.example.worldcore.storage.Storage;
import dev.example.worldcore.storage.WriteBehind;
import dev.example.worldcore.world.AttackerTracker;
import dev.example.worldcore.world.ContainerTracker;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.NamespacedKey;

/** Builds a service and a writer that never touch a database, for tests. */
public final class TestServices {

    /** Shows nothing. */
    public static final Sidebar NO_SIDEBAR = new Sidebar() {
        @Override
        public void setSection(Key section, UUID player, Component heading, List<Component> lines) {
        }

        @Override
        public void clearSection(Key section, UUID player) {
        }
    };

    /** Knows nobody; for tests that are not about damage. */
    public static final Containers NO_CONTAINERS = new ContainerTracker();
    public static final Attackers NO_ATTACKERS = new AttackerTracker(new NamespacedKey("worldcore", "test"),
            () -> 0, id -> null);

    private TestServices() {
    }

    /**
     * Creates a writer whose storage keeps nothing. Its changes stay pending until {@code tick} or
     * {@code flush} is called, so tests can read {@code depth()}.
     *
     * @return a new writer
     */
    public static WriteBehind writer() {
        Storage storage = new Storage() {
            @Override
            public Snapshot loadAll() {
                return new Snapshot(List.of(), List.of(), List.of(), List.of(), List.of(), Set.of());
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
            public int deleteHistoryBefore(String type, long before) throws StorageException {
                throw new UnsupportedOperationException("not used by this test");
            }

            @Override
            public int deleteHistory(String namespace) throws StorageException {
                throw new UnsupportedOperationException("not used by this test");
            }

            @Override
            public void write(dev.example.worldcore.storage.Batch batch) {
            }

            @Override
        public List<dev.example.worldcore.storage.HistoryRow> history(
                java.util.Collection<java.util.UUID> targets, int limit) {
            return List.of();
        }

            @Override
            public void close() {
            }
        };
        return new WriteBehind(storage, Logger.getLogger(TestServices.class.getName()), () -> 1_000L);
    }

    /**
     * Creates a service over a snapshot.
     *
     * @param snapshot the stored data to start from
     * @param writer the writer for changes
     * @return a new service with a fixed clock
     */
    public static WorldCoreService service(Snapshot snapshot, WriteBehind writer) {
        return new WorldCoreService(snapshot, writer, () -> 1_000L, (loaded, chunkX, chunkZ) -> true, java.util.logging.Logger.getLogger("test"),
                new RecordingActionBar(), NO_SIDEBAR, NO_ATTACKERS, NO_CONTAINERS, changes -> { });
    }
}
