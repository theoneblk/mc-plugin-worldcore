package dev.example.worldcore.service;

import dev.example.worldcore.api.Box;
import dev.example.worldcore.api.EntryFragment;
import dev.example.worldcore.api.Key;
import dev.example.worldcore.api.Region;
import dev.example.worldcore.api.WorldCore;
import dev.example.worldcore.api.event.SettlementChangeEvent;
import dev.example.worldcore.testing.FakeWorldCore;
import org.bukkit.plugin.Plugin;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** Runs the shared contract against the in-memory fake. */
class FakeWorldCoreContractTest extends WorldCoreContract {

    private FakeWorldCore fake;

    @Override
    WorldCore create(LongSupplier clock) {
        fake = new FakeWorldCore(clock);
        return fake;
    }

    @Override
    Region placeOverlay(UUID world, Key type, String name, Box box, String owner, int priority) {
        return fake.saveOverlay(null, world, name, type, box, owner, priority);
    }

    @Override
    void setWorldActive(UUID world, boolean active) {
        fake.setWorldActive(world, active);
    }

    @Override
    List<SettlementChangeEvent> settlementChanges() {
        return fake.settlementChanges();
    }

    @Override
    void onSettlementChange(Consumer<SettlementChangeEvent> listener) {
        fake.onSettlementChange(listener);
    }

    @Override
    Region placeRegion(UUID world, int x, int z) {
        Region region = new Region(UUID.randomUUID(), world, false, "Region " + x + " " + z,
                new Key("worldcore", "forest"), "worldcore",
                new Box(x - 100, -2048, z - 100, x + 100, 2047, z + 100), 0, 1L);
        fake.putRegion(region);
        return region;
    }

    @Override
    void setTag(UUID region, Key tag, boolean present) {
        fake.setTag(region, tag, present);
    }

    @Override
    void setChunksLoaded(boolean loaded) {
        fake.setChunksLoaded(loaded);
    }

    @Override
    void pluginDisabled(Plugin plugin) {
        fake.pluginDisabled(plugin);
    }

    @Override
    Map<Key, EntryFragment> fragments() {
        return fake.fragments();
    }
}
