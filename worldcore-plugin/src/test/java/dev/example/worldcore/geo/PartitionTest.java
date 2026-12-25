package dev.example.worldcore.geo;

import dev.example.worldcore.api.Box;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PartitionTest {

    private static final long SEED = 0x5EEDL;
    private static final int LIMIT = 1_000_000;

    @Test
    void cellAtMatchesBruteForceSearch() {
        assertMatchesBruteForce(512, 100_000, 1L);
        assertMatchesBruteForce(384, 20_000, 2L);
        assertMatchesBruteForce(768, 20_000, 3L);
    }

    @Test
    void boundsContainEveryQueriedPoint() {
        Partition partition = new Partition(SEED, Partition.DEFAULT_CELL_SIZE);
        Random random = new Random(4L);
        for (int i = 0; i < 50_000; i++) {
            int x = random.nextInt(2 * LIMIT + 1) - LIMIT;
            int z = random.nextInt(2 * LIMIT + 1) - LIMIT;
            Box box = partition.bounds(partition.cellAt(x, z));
            assertTrue(box.contains(x, 0, z), "bounds miss point " + x + "," + z);
        }
    }

    @Test
    void shuffledQueriesAgreeAndOtherSeedDiffers() {
        List<int[]> points = new ArrayList<>();
        Random random = new Random(5L);
        for (int i = 0; i < 20_000; i++) {
            points.add(new int[] {random.nextInt(2 * LIMIT + 1) - LIMIT, random.nextInt(2 * LIMIT + 1) - LIMIT});
        }
        Partition first = new Partition(SEED, 512);
        Partition second = new Partition(SEED, 512);
        List<int[]> shuffled = new ArrayList<>(points);
        Collections.shuffle(shuffled, new Random(6L));

        List<Cell> shuffledResults = new ArrayList<>();
        for (int[] p : shuffled) {
            shuffledResults.add(first.cellAt(p[0], p[1]));
        }
        for (int i = 0; i < shuffled.size(); i++) {
            int[] p = shuffled.get(i);
            assertEquals(second.cellAt(p[0], p[1]), shuffledResults.get(i));
        }

        Partition other = new Partition(SEED + 1, 512);
        boolean differs = false;
        for (int[] p : points) {
            if (!other.cellAt(p[0], p[1]).equals(first.cellAt(p[0], p[1]))) {
                differs = true;
                break;
            }
        }
        assertTrue(differs, "a different seed should give different cells somewhere");
    }

    @Test
    void extremeCoordinatesDoNotThrow() {
        Partition partition = new Partition(SEED, 512);
        int[] extremes = {Integer.MIN_VALUE, Integer.MIN_VALUE + 1, -1, 0, 1, Integer.MAX_VALUE - 1, Integer.MAX_VALUE};
        for (int x : extremes) {
            for (int z : extremes) {
                Cell cell = partition.cellAt(x, z);
                Box box = partition.bounds(cell);
                assertTrue(box.contains(x, 0, z));
            }
        }
    }

    @Test
    void rejectsCellSizeBelowSixteen() {
        assertThrows(IllegalArgumentException.class, () -> new Partition(SEED, 15));
        assertEquals(16, new Partition(SEED, 16).cellSize());
    }

    private static void assertMatchesBruteForce(int size, int count, long pointSeed) {
        Partition partition = new Partition(SEED, size);
        Random random = new Random(pointSeed);
        for (int i = 0; i < count; i++) {
            int x = random.nextInt(2 * LIMIT + 1) - LIMIT;
            int z = random.nextInt(2 * LIMIT + 1) - LIMIT;
            assertEquals(bruteForce(partition, x, z), partition.cellAt(x, z),
                "size " + size + " point " + x + "," + z);
        }
    }

    /** Searches a 7x7 block of cells around the point, which is wider than cellAt's 3x3 search. */
    private static Cell bruteForce(Partition partition, int bx, int bz) {
        int size = partition.cellSize();
        int cx0 = Math.floorDiv(bx, size);
        int cz0 = Math.floorDiv(bz, size);
        int bestX = 0;
        int bestZ = 0;
        double best = Double.POSITIVE_INFINITY;
        for (int cx = cx0 - 3; cx <= cx0 + 3; cx++) {
            for (int cz = cz0 - 3; cz <= cz0 + 3; cz++) {
                double dx = partition.siteX(cx, cz) - bx;
                double dz = partition.siteZ(cx, cz) - bz;
                double d = dx * dx + dz * dz;
                if (d < best) {
                    best = d;
                    bestX = cx;
                    bestZ = cz;
                }
            }
        }
        return new Cell(bestX, bestZ);
    }
}
