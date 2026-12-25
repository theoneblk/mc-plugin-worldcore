package dev.example.worldcore.service;

import dev.example.worldcore.api.PlacedBlocks;
import dev.example.worldcore.storage.PlacedBlockRow;
import dev.example.worldcore.storage.WriteBehind;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;

/** The blocks players placed, by chunk, and which ones plugins want remembered. Main thread only. */
public final class PlacedBlockStore implements PlacedBlocks {

    private record ChunkId(UUID world, int x, int z) {
        static ChunkId of(PlacedBlockRow at) {
            return new ChunkId(at.world(), at.x() >> 4, at.z() >> 4);
        }
    }

    private final WriteBehind writer;
    private final Map<ChunkId, Set<PlacedBlockRow>> placed = new HashMap<>();
    /** Destroyed in an event whose other listeners may still ask about them. */
    private final Set<PlacedBlockRow> leaving = new HashSet<>();
    private final Map<String, Predicate<Block>> wanted = new HashMap<>();

    PlacedBlockStore(Collection<PlacedBlockRow> stored, WriteBehind writer) {
        this.writer = writer;
        stored.forEach(at -> placed.computeIfAbsent(ChunkId.of(at), id -> new HashSet<>()).add(at));
    }

    void remember(String namespace, Predicate<Block> blocks) {
        wanted.put(namespace, blocks);
    }

    void namespaceReleased(String namespace) {
        wanted.remove(namespace);
    }

    @Override
    public boolean isPlaced(Block block) {
        return contains(at(block));
    }

    @Override
    public Set<Block> in(Chunk chunk) {
        World world = chunk.getWorld();
        return placed.getOrDefault(new ChunkId(world.getUID(), chunk.getX(), chunk.getZ()), Set.of()).stream()
                .map(at -> world.getBlockAt(at.x(), at.y(), at.z())).collect(Collectors.toUnmodifiableSet());
    }

    /** A player placed the block. One that no plugin wants still takes the place of what was there. */
    public void placed(Block block) {
        if (wanted.values().stream().anyMatch(blocks -> blocks.test(block))) {
            add(at(block));
        } else {
            remove(at(block));
        }
    }

    /** The block is being destroyed. It is forgotten by {@link #forgetDestroyed}. */
    public void destroyed(Block block) {
        PlacedBlockRow at = at(block);
        if (contains(at)) {
            leaving.add(at);
        }
    }

    /** Forgets the destroyed blocks. Call it when the listeners of those events are done. */
    public void forgetDestroyed() {
        List.copyOf(leaving).forEach(this::remove);
    }

    /** A piston moves the blocks. */
    public void moved(List<Block> blocks, BlockFace direction) {
        List<PlacedBlockRow> arriving = new ArrayList<>();
        for (Block block : blocks) {
            if (isPlaced(block)) {
                remove(at(block));
                arriving.add(at(block.getRelative(direction)));
            }
        }
        arriving.forEach(this::add); // last, as a block can move to where another one was
    }

    private boolean contains(PlacedBlockRow at) {
        return placed.getOrDefault(ChunkId.of(at), Set.of()).contains(at);
    }

    private void add(PlacedBlockRow at) {
        leaving.remove(at);
        if (placed.computeIfAbsent(ChunkId.of(at), id -> new HashSet<>()).add(at)) {
            writer.put(at);
        }
    }

    private void remove(PlacedBlockRow at) {
        leaving.remove(at);
        ChunkId chunk = ChunkId.of(at);
        Set<PlacedBlockRow> blocks = placed.get(chunk);
        if (blocks != null && blocks.remove(at)) {
            writer.remove(at);
            if (blocks.isEmpty()) {
                placed.remove(chunk);
            }
        }
    }

    private static PlacedBlockRow at(Block block) {
        return new PlacedBlockRow(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
    }
}
