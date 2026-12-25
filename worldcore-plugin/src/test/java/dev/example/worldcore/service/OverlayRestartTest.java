package dev.example.worldcore.service;

import dev.example.worldcore.api.Box;
import dev.example.worldcore.api.Key;
import dev.example.worldcore.api.Region;
import dev.example.worldcore.api.WorldCore;
import dev.example.worldcore.storage.H2Storage;
import dev.example.worldcore.storage.WriteBehind;
import dev.example.worldcore.testing.RecordingActionBar;
import dev.example.worldcore.testsupport.TestServices;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Overlays, their ids, their order and their tags come back the same after a restart. */
class OverlayRestartTest {

    private static final Logger LOG = Logger.getLogger(OverlayRestartTest.class.getName());
    private static final Key ZONE = new Key("alpha", "zone");
    private static final Key HOT = new Key("alpha", "hot");
    private static final LoadedChunks LOADED = (loadedWorld, chunkX, chunkZ) -> true;

    @TempDir
    Path dir;

    @Test
    void overlaysTheirIdsTheirOrderAndTheirTagsSurviveARestart() throws Exception {
        Path path = dir.resolve("worldcore");
        UUID world = UUID.randomUUID();
        long[] now = {1_000L};

        H2Storage first = new H2Storage(path);
        WriteBehind firstWriter = new WriteBehind(first, LOG, () -> now[0]);
        WorldCoreService before = new WorldCoreService(first.loadAll(), firstWriter, () -> now[0], LOADED, LOG,
                new RecordingActionBar(), TestServices.NO_SIDEBAR, TestServices.NO_ATTACKERS, TestServices.NO_CONTAINERS, event -> { });
        before.registerWorld(world, "overworld", 7L);
        Region low = before.saveOverlay(null, world, "Low", WorldCore.SETTLEMENT,
                new Box(-20, -64, -20, 20, 319, 20), Region.OWNER_WORLDCORE, 0);
        now[0] = 2_000L;
        Region high = before.saveOverlay(null, world, "High", ZONE, new Box(-5, -64, -5, 5, 319, 5), "alpha", 3);
        before.setTag(high.id(), HOT, true);
        assertEquals(List.of(), firstWriter.close(Duration.ofSeconds(10)));
        first.close();

        H2Storage second = new H2Storage(path);
        WriteBehind secondWriter = new WriteBehind(second, LOG, () -> now[0]);
        WorldCoreService after = new WorldCoreService(second.loadAll(), secondWriter, () -> now[0], LOADED, LOG,
                new RecordingActionBar(), TestServices.NO_SIDEBAR, TestServices.NO_ATTACKERS, TestServices.NO_CONTAINERS, event -> { });
        after.registerWorld(world, "overworld", 7L);
        after.claim(WorldCoreContract.plugin("Alpha", true));

        assertEquals(List.of(high, low), after.overlays(world, 0, 0, 0));
        assertEquals(Optional.of(high), after.region(high.id()));
        assertEquals(Optional.of(low), after.settlement(world, 0, 0, 0));
        assertEquals(Set.of(HOT), after.tags(high.id()));
        assertTrue(after.baseRegions(world).isEmpty());
        assertEquals(List.of(), secondWriter.close(Duration.ofSeconds(10)));
        second.close();
    }

    @Test
    void theLongestTypeIsSavedAndDoesNotBlockOtherWrites() throws Exception {
        Key longest = new Key("a".repeat(64), "b".repeat(64));
        UUID world = UUID.randomUUID();
        H2Storage storage = new H2Storage(dir.resolve("types"));
        WorldCoreService service = TestServices.service(storage.loadAll(),
                new WriteBehind(storage, LOG, () -> 1_000L));

        UUID id = service.saveOverlay(null, world, "Long", longest,
                new Box(0, 0, 0, 9, 9, 9), "worldcore", 0).id();
        service.save().get(5, TimeUnit.SECONDS);

        assertTrue(storage.loadAll().regions().stream()
                .anyMatch(row -> row.id().equals(id) && row.type().equals(longest.toString())));
        storage.close();
    }
}
