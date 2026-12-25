package dev.example.worldcore.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.example.worldcore.api.Box;
import dev.example.worldcore.api.Key;
import dev.example.worldcore.api.Region;
import dev.example.worldcore.api.WorldCore;
import dev.example.worldcore.testing.FakeWorldCore;
import java.lang.reflect.Proxy;
import java.util.Optional;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.World;
import org.junit.jupiter.api.Test;

/** The lookups that WorldCore builds from its others. */
class LookupHelpersTest {

    private static final Key SAFE = new Key("test", "safe");

    private final FakeWorldCore core = new FakeWorldCore();
    private final UUID world = UUID.randomUUID();

    @Test
    void aTagCountsOnAnOverlayAndOnTheBaseRegion() {
        Region base = region(false, new Box(0, 0, 0, 99, 99, 99));
        Region overlay = region(true, new Box(0, 0, 0, 9, 99, 9));

        assertFalse(core.hasTag(world, 5, 50, 5, SAFE));
        core.setTag(overlay.id(), SAFE, true);
        assertTrue(core.hasTag(world, 5, 50, 5, SAFE));
        assertFalse(core.hasTag(world, 50, 50, 50, SAFE));

        core.setTag(overlay.id(), SAFE, false);
        core.setTag(base.id(), SAFE, true);
        assertTrue(core.hasTag(world, 5, 50, 5, SAFE));
    }

    @Test
    void aLocationIsLookedUpInItsWorld() {
        Region base = region(false, new Box(0, 0, 0, 99, 99, 99));
        Region town = new Region(UUID.randomUUID(), world, true, "Town", WorldCore.SETTLEMENT,
                Region.OWNER_ADMIN, new Box(-9, 0, -9, -1, 99, -1), 0, 0L);
        core.putRegion(town);
        core.setTag(town.id(), SAFE, true);
        World loaded = (World) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {World.class},
                (proxy, method, args) -> method.getName().equals("getUID") ? world : null);

        assertEquals(Optional.of(base), core.baseRegion(new Location(loaded, 5.5, 50, 5.5)));
        assertEquals(Optional.of(town), core.settlement(new Location(loaded, -0.5, 50, -0.5)));
        assertTrue(core.hasTag(new Location(loaded, -0.5, 50, -0.5), SAFE));

        Location nowhere = new Location(null, 5, 50, 5);
        assertEquals(Optional.empty(), core.baseRegion(nowhere));
        assertEquals(Optional.empty(), core.settlement(nowhere));
        assertFalse(core.hasTag(nowhere, SAFE));
    }

    @Test
    void anUnknownPlayerIsNamedByTheirId() {
        UUID alex = UUID.randomUUID();
        assertEquals(alex.toString(), core.displayName(alex));
        core.putPlayer(alex, "Alex");
        assertEquals("Alex", core.displayName(alex));
    }

    private Region region(boolean overlay, Box bounds) {
        Region region = new Region(UUID.randomUUID(), world, overlay, "Test", new Key("test", "area"),
                Region.OWNER_ADMIN, bounds, 0, 0L);
        core.putRegion(region);
        return region;
    }
}
