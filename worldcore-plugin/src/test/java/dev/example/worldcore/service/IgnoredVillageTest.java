package dev.example.worldcore.service;

import dev.example.worldcore.api.Box;
import dev.example.worldcore.api.Region;
import dev.example.worldcore.api.WorldCore;
import dev.example.worldcore.storage.H2Storage;
import dev.example.worldcore.storage.WriteBehind;
import dev.example.worldcore.testsupport.TestServices;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Villages an administrator deleted or resized are ignored by discovery, and stay ignored after a restart. Only
 * administrator actions add to the ignored set.
 */
class IgnoredVillageTest {

    private static final Logger LOG = Logger.getLogger(IgnoredVillageTest.class.getName());
    private static final UUID WORLD = UUID.randomUUID();

    @TempDir
    Path dir;

    /** A box whose centre lies in chunk (0, 0). */
    private static final Box NEAR = new Box(0, -64, 0, 31, 319, 31);
    /** A box whose centre lies in chunk (10, 10). */
    private static final Box FAR = new Box(160, -64, 160, 191, 319, 191);
    /** A box with negative coordinates whose centre lies in chunk (-3, -3). */
    private static final Box NEGATIVE = new Box(-40, -64, -40, -25, 319, -25);

    @Test
    void deletingAnAdminVillageIgnoresItsCentreChunk() throws Exception {
        H2Storage storage = new H2Storage(dir.resolve("worldcore"));
        WriteBehind writer = new WriteBehind(storage, LOG, () -> 1_000L);
        WorldCoreService service = TestServices.service(storage.loadAll(), writer);
        Region village = service.saveOverlay(null, WORLD, "Hill", WorldCore.SETTLEMENT, NEAR,
                Region.OWNER_WORLDCORE, 0);

        assertFalse(service.isVillageIgnored(WORLD, 0, 0));
        service.removeOverlay(village.id());

        assertTrue(service.isVillageIgnored(WORLD, 0, 0));
        assertFalse(service.isVillageIgnored(WORLD, 10, 10));
        storage.close();
    }

    @Test
    void aRefusedResizeDoesNotIgnoreTheVillage() throws Exception {
        H2Storage storage = new H2Storage(dir.resolve("worldcore"));
        WriteBehind writer = new WriteBehind(storage, LOG, () -> 1_000L);
        WorldCoreService service = TestServices.service(storage.loadAll(), writer);
        Region village = service.saveOverlay(null, WORLD, "Hill", WorldCore.SETTLEMENT, NEAR,
                Region.OWNER_WORLDCORE, 0);

        assertThrows(IllegalArgumentException.class,
                () -> service.resizeSettlement(village.id(), new Box(0, -64, 0, 9_999, 319, 9_999)));

        assertFalse(service.isVillageIgnored(WORLD, 0, 0));
        storage.close();
    }

    @Test
    void resizingAnAdminVillageIgnoresTheOldCentreAndDeletingItIgnoresTheNew() throws Exception {
        H2Storage storage = new H2Storage(dir.resolve("worldcore"));
        WriteBehind writer = new WriteBehind(storage, LOG, () -> 1_000L);
        WorldCoreService service = TestServices.service(storage.loadAll(), writer);
        Region village = service.saveOverlay(null, WORLD, "Hill", WorldCore.SETTLEMENT, NEAR,
                Region.OWNER_WORLDCORE, 0);

        service.resizeSettlement(village.id(), FAR);
        assertTrue(service.isVillageIgnored(WORLD, 0, 0), "the village belongs to this settlement already");
        assertFalse(service.isVillageIgnored(WORLD, 10, 10));

        service.removeOverlay(village.id());
        assertTrue(service.isVillageIgnored(WORLD, 0, 0));
        assertTrue(service.isVillageIgnored(WORLD, 10, 10));
        storage.close();
    }

    @Test
    void theIgnoredVillagesSurviveARestart() throws Exception {
        H2Storage storage = new H2Storage(dir.resolve("worldcore"));
        WriteBehind writer = new WriteBehind(storage, LOG, () -> 1_000L);
        WorldCoreService service = TestServices.service(storage.loadAll(), writer);
        Region village = service.saveOverlay(null, WORLD, "Hill", WorldCore.SETTLEMENT, NEAR,
                Region.OWNER_WORLDCORE, 0);
        service.resizeSettlement(village.id(), FAR);
        service.removeOverlay(village.id());
        service.save().get(10, TimeUnit.SECONDS);
        storage.close();

        H2Storage reopened = new H2Storage(dir.resolve("worldcore"));
        WorldCoreService second = TestServices.service(reopened.loadAll(),
                new WriteBehind(reopened, LOG, () -> 2_000L));
        assertTrue(second.isVillageIgnored(WORLD, 0, 0));
        assertTrue(second.isVillageIgnored(WORLD, 10, 10));
        assertFalse(second.isVillageIgnored(WORLD, 1, 1));
        reopened.close();
    }

    @Test
    void negativeCentresAreRoundedDown() throws Exception {
        H2Storage storage = new H2Storage(dir.resolve("worldcore"));
        WriteBehind writer = new WriteBehind(storage, LOG, () -> 1_000L);
        WorldCoreService service = TestServices.service(storage.loadAll(), writer);
        Region village = service.saveOverlay(null, WORLD, "Mire", WorldCore.SETTLEMENT, NEGATIVE,
                Region.OWNER_WORLDCORE, 0);
        service.removeOverlay(village.id());

        assertTrue(service.isVillageIgnored(WORLD, -3, -3));
        assertFalse(service.isVillageIgnored(WORLD, -2, -2));
        storage.close();
    }

    @Test
    void aPluginsOwnSettlementAddsNothing() throws Exception {
        H2Storage storage = new H2Storage(dir.resolve("worldcore"));
        WriteBehind writer = new WriteBehind(storage, LOG, () -> 1_000L);
        WorldCoreService service = TestServices.service(storage.loadAll(), writer);
        Region mine = service.saveOverlay(null, WORLD, "Plugin", WorldCore.SETTLEMENT, NEAR, "alpha", 0);
        service.removeOverlay(mine.id());
        assertFalse(service.isVillageIgnored(WORLD, 0, 0));
        storage.close();
    }
}
