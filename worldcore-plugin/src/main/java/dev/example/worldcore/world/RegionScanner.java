package dev.example.worldcore.world;

import dev.example.worldcore.api.BiomeGroup;
import dev.example.worldcore.api.Box;
import dev.example.worldcore.geo.Cell;
import dev.example.worldcore.geo.Partition;
import dev.example.worldcore.service.WorldCoreService;
import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.generator.BiomeProvider;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Creates base regions for the cells a loaded chunk touches. Main thread only.
 *
 * <p>A region's type is the most common biome group across its cell. The biomes come from the world's biome
 * generator and not from blocks, so no chunk is loaded and the type does not depend on where players arrive first.
 */
public final class RegionScanner {

    private static final int CHUNK_SIZE = 16;
    /** Samples along the width of a cell. A cell reaches a quarter of its width from its site, so it gets some. */
    private static final int SAMPLES_PER_CELL = 8;

    private final WorldCoreService service;
    private final BiomeKeys biomeKeys;

    /**
     * Creates a scanner.
     *
     * @param service the service that holds the regions
     */
    public RegionScanner(WorldCoreService service) {
        this(service, RegionScanner::generatedBiome);
    }

    /** The biome the world generates at its top, which is above every cave biome. */
    private static String generatedBiome(World world, int x, int z) {
        BiomeProvider custom = world.getBiomeProvider(); // null unless a plugin generates this world
        BiomeProvider provider = custom != null ? custom : world.vanillaBiomeProvider();
        return provider.getBiome(world, x, world.getMaxHeight() - 1, z).getKey().asString();
    }

    /** Creates a scanner that reads biome keys through the given source. Tests use this seam. */
    RegionScanner(WorldCoreService service, BiomeKeys biomeKeys) {
        this.service = Objects.requireNonNull(service, "service");
        this.biomeKeys = Objects.requireNonNull(biomeKeys, "biomeKeys");
    }

    /**
     * Creates the base region of every cell this chunk touches that has no region yet. A cell that
     * already has a record is left alone, so rescanning a chunk creates nothing new.
     *
     * @param chunk a loaded chunk
     */
    public void scan(Chunk chunk) {
        World world = chunk.getWorld();
        UUID id = world.getUID();
        Optional<Partition> partition = service.partition(id);
        if (partition.isEmpty()) {
            return;
        }
        Partition grid = partition.get();
        int minX = chunk.getX() * CHUNK_SIZE;
        int minZ = chunk.getZ() * CHUNK_SIZE;
        int maxX = minX + CHUNK_SIZE - 1;
        int maxZ = minZ + CHUNK_SIZE - 1;

        // A Voronoi cell is convex. If the four corner columns share a cell, the whole chunk lies in
        // it, so one lookup decides. Otherwise every column is checked.
        Set<Cell> cells = new LinkedHashSet<>();
        Cell corner = grid.cellAt(minX, minZ);
        if (corner.equals(grid.cellAt(minX, maxZ))
                && corner.equals(grid.cellAt(maxX, minZ))
                && corner.equals(grid.cellAt(maxX, maxZ))) {
            cells.add(corner);
        } else {
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) {
                    cells.add(grid.cellAt(x, z));
                }
            }
        }

        for (Cell cell : cells) {
            if (!service.hasRegion(id, cell)) {
                service.materialise(id, cell, mostCommonGroup(world, grid, cell));
            }
        }
    }

    private BiomeGroup mostCommonGroup(World world, Partition grid, Cell cell) {
        Map<BiomeGroup, Integer> counts = new EnumMap<>(BiomeGroup.class);
        Box bounds = grid.bounds(cell);
        int step = grid.cellSize() / SAMPLES_PER_CELL;
        for (int x = bounds.minX(); x <= bounds.maxX(); x += step) {
            for (int z = bounds.minZ(); z <= bounds.maxZ(); z += step) {
                if (grid.cellAt(x, z).equals(cell)) {
                    counts.merge(BiomeGroup.of(biomeKeys.keyAt(world, x, z)), 1, Integer::sum);
                }
            }
        }
        return Collections.max(counts.entrySet(), Map.Entry.comparingByValue()).getKey();
    }

    /** Gives the biome key of a block column, such as {@code minecraft:plains}. */
    @FunctionalInterface
    interface BiomeKeys {

        /**
         * Returns the biome key of a column, without loading its chunk.
         *
         * @param world the world, which must be loaded
         * @param x the block x of the column
         * @param z the block z of the column
         * @return the biome key
         */
        String keyAt(World world, int x, int z);
    }
}
