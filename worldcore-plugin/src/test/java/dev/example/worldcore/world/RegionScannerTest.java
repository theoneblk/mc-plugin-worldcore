package dev.example.worldcore.world;

import dev.example.worldcore.api.BiomeGroup;
import dev.example.worldcore.geo.Cell;
import dev.example.worldcore.geo.Partition;
import dev.example.worldcore.service.WorldCoreService;
import dev.example.worldcore.storage.Snapshot;
import dev.example.worldcore.storage.WriteBehind;
import dev.example.worldcore.testsupport.TestServices;
import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.generator.BiomeProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RegionScannerTest {

    private static final long SEED = 99L;
    private static final UUID WORLD = UUID.randomUUID();
    private static final int CHUNK_SIZE = 16;

    private Partition partition;
    private WriteBehind writer;
    private WorldCoreService service;
    private RegionScanner scanner;
    private World world;
    private List<int[]> columnsRead;
    private AtomicInteger biomeReads;

    @BeforeEach
    void setUp() {
        partition = new Partition(SEED, Partition.DEFAULT_CELL_SIZE);
        writer = TestServices.writer();
        service = TestServices.service(new Snapshot(List.of(), List.of(), List.of(), List.of(), List.of(), Set.of()), writer);
        service.registerWorld(WORLD, "overworld", SEED);
        columnsRead = new ArrayList<>();
        biomeReads = new AtomicInteger();
        world = mock(World.class);
        when(world.getUID()).thenReturn(WORLD);
        useBiome((x, z) -> "minecraft:plains");
    }

    /** Makes every column report the biome key the function returns for it, and records the reads. */
    private void useBiome(BiFunction<Integer, Integer, String> biomeAt) {
        scanner = new RegionScanner(service, (w, x, z) -> {
            columnsRead.add(new int[] {x, z});
            biomeReads.incrementAndGet();
            return biomeAt.apply(x, z);
        });
    }

    private Chunk chunk(int chunkX, int chunkZ) {
        Chunk chunk = mock(Chunk.class);
        when(chunk.getWorld()).thenReturn(world);
        when(chunk.getX()).thenReturn(chunkX);
        when(chunk.getZ()).thenReturn(chunkZ);
        return chunk;
    }

    /** The first chunk, in x then z order, whose columns all lie in one cell. */
    private int[] singleCellChunk() {
        for (int cx = 0; cx < 200; cx++) {
            for (int cz = 0; cz < 200; cz++) {
                if (cellsOf(cx, cz).size() == 1) {
                    return new int[] {cx, cz};
                }
            }
        }
        throw new AssertionError("no single-cell chunk found");
    }

    /** The first chunk, in x then z order, that touches more than one cell. */
    private int[] borderChunk() {
        for (int cx = 0; cx < 200; cx++) {
            for (int cz = 0; cz < 200; cz++) {
                if (cellsOf(cx, cz).size() > 1) {
                    return new int[] {cx, cz};
                }
            }
        }
        throw new AssertionError("no border chunk found");
    }

    /** Every cell found by checking all 256 columns of the chunk. */
    private Set<Cell> cellsOf(int cx, int cz) {
        Set<Cell> cells = new HashSet<>();
        for (int x = cx * CHUNK_SIZE; x < cx * CHUNK_SIZE + CHUNK_SIZE; x++) {
            for (int z = cz * CHUNK_SIZE; z < cz * CHUNK_SIZE + CHUNK_SIZE; z++) {
                cells.add(partition.cellAt(x, z));
            }
        }
        return cells;
    }

    @Test
    void chunkInOneCellCreatesOneRegion() {
        int[] chunk = singleCellChunk();
        Cell cell = partition.cellAt(chunk[0] * CHUNK_SIZE, chunk[1] * CHUNK_SIZE);

        scanner.scan(chunk(chunk[0], chunk[1]));

        assertEquals(1, service.baseRegions(WORLD).size());
        assertTrue(service.hasRegion(WORLD, cell));
    }

    @Test
    void chunkAcrossABorderCreatesEveryCellTheBruteForceCheckFinds() {
        int[] chunk = borderChunk();
        Set<Cell> expected = cellsOf(chunk[0], chunk[1]);

        scanner.scan(chunk(chunk[0], chunk[1]));

        assertEquals(expected.size(), service.baseRegions(WORLD).size());
        for (Cell cell : expected) {
            assertTrue(service.hasRegion(WORLD, cell), "missing region at " + cell);
        }
    }

    @Test
    void onlyColumnsInsideTheCellAreSampled() {
        int[] chunk = singleCellChunk();
        Cell cell = partition.cellAt(chunk[0] * CHUNK_SIZE, chunk[1] * CHUNK_SIZE);

        scanner.scan(chunk(chunk[0], chunk[1]));

        assertTrue(columnsRead.size() >= 16 && columnsRead.size() <= 200, "samples: " + columnsRead.size());
        for (int[] column : columnsRead) {
            assertEquals(cell, partition.cellAt(column[0], column[1]));
        }
    }

    @Test
    void theTypeIsTheMostCommonBiomeAndNotTheOneInTheLoadedChunk() {
        int[] chunk = singleCellChunk();
        int minX = chunk[0] * CHUNK_SIZE;
        int minZ = chunk[1] * CHUNK_SIZE;
        useBiome((x, z) -> Math.abs(x - minX) < 80 && Math.abs(z - minZ) < 80 ? "minecraft:river" : "minecraft:taiga");

        scanner.scan(chunk(chunk[0], chunk[1]));

        assertEquals(BiomeGroup.FOREST.type(), service.baseRegion(WORLD, minX, minZ).orElseThrow().type());
    }

    /** A Biome cannot exist without a server, so an exception marks the call that is expected. */
    @Test
    void theWorldsBiomeGeneratorIsAskedAtTheTopAndAPluginsGeneratorComesFirst() {
        int[] chunk = singleCellChunk();
        BiomeProvider vanilla = mock(BiomeProvider.class);
        BiomeProvider custom = mock(BiomeProvider.class);
        when(world.getMaxHeight()).thenReturn(320);
        when(world.vanillaBiomeProvider()).thenReturn(vanilla);
        when(vanilla.getBiome(eq(world), anyInt(), eq(319), anyInt())).thenThrow(new IllegalStateException("vanilla"));
        when(custom.getBiome(eq(world), anyInt(), eq(319), anyInt())).thenThrow(new IllegalStateException("custom"));
        RegionScanner real = new RegionScanner(service);
        Chunk loaded = chunk(chunk[0], chunk[1]);

        assertEquals("vanilla", assertThrows(IllegalStateException.class, () -> real.scan(loaded)).getMessage());
        when(world.getBiomeProvider()).thenReturn(custom);
        assertEquals("custom", assertThrows(IllegalStateException.class, () -> real.scan(loaded)).getMessage());
        verify(world, never()).getHighestBlockAt(anyInt(), anyInt());
    }

    @Test
    void rescanningACoveredChunkCreatesNothingNew() {
        int[] chunk = borderChunk();
        scanner.scan(chunk(chunk[0], chunk[1]));
        int regions = service.baseRegions(WORLD).size();
        int depth = writer.depth();

        scanner.scan(chunk(chunk[0], chunk[1]));

        assertEquals(regions, service.baseRegions(WORLD).size());
        assertEquals(depth, writer.depth());
    }

    @Test
    void unregisteredWorldDoesNothing() {
        UUID other = UUID.randomUUID();
        World unknown = mock(World.class);
        when(unknown.getUID()).thenReturn(other);
        Chunk chunk = mock(Chunk.class);
        when(chunk.getWorld()).thenReturn(unknown);
        when(chunk.getX()).thenReturn(0);
        when(chunk.getZ()).thenReturn(0);

        scanner.scan(chunk);

        assertEquals(0, biomeReads.get());
        assertTrue(service.baseRegions(other).isEmpty());
        assertFalse(service.partition(other).isPresent());
    }
}
