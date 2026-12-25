package dev.example.worldcore.geo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.example.worldcore.api.Box;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The merge check must give exactly the answer of looking at every block column. */
class TouchingTest {

    @Test
    void agreesWithCheckingEveryColumn() {
        Random random = new Random(42);
        int touching = 0;
        int apart = 0;
        for (int round = 0; round < 800; round++) {
            int size = new int[] {16, 17, 40, 100}[round % 4];
            Partition partition = new Partition(random.nextLong(), size);
            Set<Cell> first = cells(random);
            Set<Cell> second = cells(random);
            second.removeAll(first);
            if (second.isEmpty()) {
                continue;
            }
            boolean expected = everyColumn(partition, first, second);
            assertEquals(expected, touch(partition, first, second),
                    () -> "seed " + partition.seed() + ", size " + size + ": " + first + " and " + second);
            if (expected) {
                touching++;
            } else {
                apart++;
            }
        }
        assertTrue(touching > 80 && apart > 80, touching + " touching, " + apart + " apart");
    }

    @Test
    void agreesAtTheDefaultCellSizeForEveryNearbyCell() {
        Partition partition = new Partition(7331L, Partition.DEFAULT_CELL_SIZE);
        Set<Cell> first = Set.of(new Cell(0, 0));
        for (int x = 0; x <= 2; x++) {
            for (int z = 0; z <= 2; z++) {
                if (x != 0 || z != 0) {
                    Set<Cell> second = Set.of(new Cell(x, z));
                    assertEquals(everyColumn(partition, first, second), touch(partition, first, second),
                            "cell " + x + ", " + z);
                }
            }
        }
    }

    private static Set<Cell> cells(Random random) {
        Set<Cell> cells = new HashSet<>();
        int count = 1 + random.nextInt(4);
        for (int i = 0; i < count; i++) {
            cells.add(new Cell(random.nextInt(6) - 3, random.nextInt(6) - 3));
        }
        return cells;
    }

    private static boolean touch(Partition partition, Set<Cell> first, Set<Cell> second) {
        return Touching.touch(partition, union(partition, first), union(partition, second),
                first::contains, second::contains);
    }

    private static boolean everyColumn(Partition partition, Set<Cell> first, Set<Cell> second) {
        Box a = union(partition, first);
        for (int x = a.minX(); x <= a.maxX(); x++) {
            for (int z = a.minZ(); z <= a.maxZ(); z++) {
                if (first.contains(partition.cellAt(x, z)) && (second.contains(partition.cellAt(x + 1, z))
                        || second.contains(partition.cellAt(x - 1, z))
                        || second.contains(partition.cellAt(x, z + 1))
                        || second.contains(partition.cellAt(x, z - 1)))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static Box union(Partition partition, Set<Cell> cells) {
        Box union = null;
        for (Cell cell : cells) {
            Box box = partition.bounds(cell);
            union = union == null ? box : new Box(Math.min(union.minX(), box.minX()), box.minY(),
                    Math.min(union.minZ(), box.minZ()), Math.max(union.maxX(), box.maxX()), box.maxY(),
                    Math.max(union.maxZ(), box.maxZ()));
        }
        return union;
    }
}
