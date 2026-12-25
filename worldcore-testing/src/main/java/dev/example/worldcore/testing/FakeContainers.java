package dev.example.worldcore.testing;

import dev.example.worldcore.api.ContainerOwner;
import dev.example.worldcore.api.Containers;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.bukkit.block.Block;

/** Containers whose owners the test sets. Every block counts as a container, and events are not followed. */
public final class FakeContainers implements Containers {

    private final Map<Block, ContainerOwner> owners = new HashMap<>();

    @Override
    public Optional<ContainerOwner> owner(Block block) {
        return Optional.ofNullable(owners.get(block));
    }

    @Override
    public boolean setOwner(Block block, ContainerOwner owner) {
        owners.put(block, owner);
        return true;
    }
}
