package dev.example.worldcore.testing;

import dev.example.worldcore.api.PlacedBlocks;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.bukkit.Chunk;
import org.bukkit.block.Block;

/** Remembers placed blocks as WorldCore does, but the test says what happens to them. */
public final class FakePlacedBlocks implements PlacedBlocks {

    private record Spot(UUID world, int x, int y, int z) {
        static Spot of(Block block) {
            return new Spot(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
        }
    }

    private final Set<Spot> placed = new HashSet<>();
    private final Map<String, Predicate<Block>> wanted = new HashMap<>();

    /** As {@code Namespace#rememberPlaced}. */
    public void remember(String namespace, Predicate<Block> blocks) {
        wanted.put(namespace, blocks);
    }

    void namespaceReleased(String namespace) {
        wanted.remove(namespace);
    }

    /** A player placed the block. It is remembered if a plugin asked for it. */
    public void place(Block block) {
        if (wanted.values().stream().anyMatch(blocks -> blocks.test(block))) {
            placed.add(Spot.of(block));
        } else {
            placed.remove(Spot.of(block));
        }
    }

    /** The block was destroyed, and the listeners of that event are done. */
    public void destroy(Block block) {
        placed.remove(Spot.of(block));
    }

    @Override
    public boolean isPlaced(Block block) {
        return placed.contains(Spot.of(block));
    }

    @Override
    public Set<Block> in(Chunk chunk) {
        UUID world = chunk.getWorld().getUID();
        return placed.stream()
                .filter(at -> at.world().equals(world) && at.x() >> 4 == chunk.getX() && at.z() >> 4 == chunk.getZ())
                .map(at -> chunk.getWorld().getBlockAt(at.x(), at.y(), at.z())).collect(Collectors.toUnmodifiableSet());
    }
}
