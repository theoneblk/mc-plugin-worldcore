package dev.example.worldcore.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BoxTest {

    @Test
    void theCornersCanBeInAnyOrder() {
        assertEquals(new Box(-5, 0, 2, 1, 20, 3), Box.between(1, 0, 3, -5, 20, 2));
    }

    @Test
    void containsIncludesEveryEdge() {
        Box box = new Box(0, 0, 0, 10, 20, 30);
        assertTrue(box.contains(0, 0, 0));
        assertTrue(box.contains(10, 20, 30));
        assertTrue(box.contains(10, 0, 15));
        assertFalse(box.contains(11, 0, 0));
        assertFalse(box.contains(0, -1, 0));
    }

    @Test
    void touchingBoxesIntersect() {
        Box a = new Box(0, 0, 0, 10, 10, 10);
        Box touching = new Box(10, 10, 10, 20, 20, 20);
        Box apart = new Box(11, 0, 0, 20, 10, 10);
        assertTrue(a.intersects(touching));
        assertTrue(touching.intersects(a));
        assertFalse(a.intersects(apart));
    }

    @Test
    void negativeCoordinatesWork() {
        Box box = new Box(-10, -5, -10, -1, 5, -1);
        assertTrue(box.contains(-1, -5, -10));
        assertFalse(box.contains(0, 0, 0));
        assertTrue(box.intersects(new Box(-3, 0, -3, 3, 3, 3)));
        assertEquals(10L * 11L * 10L, box.volume());
    }

    @Test
    void volumeCountsBlocks() {
        assertEquals(1L, new Box(4, 4, 4, 4, 4, 4).volume());
        assertEquals(2L * 3L * 4L, new Box(0, 0, 0, 1, 2, 3).volume());
    }

    @Test
    void volumeBeyondIntRangeIsExact() {
        Box huge = new Box(Integer.MIN_VALUE, 0, 0, Integer.MAX_VALUE, 0, 0);
        assertEquals(4294967296L, huge.volume());
        Box big = new Box(0, 0, 0, 100_000, 100_000, 100_000);
        assertEquals(100_001L * 100_001L * 100_001L, big.volume());
    }

    @Test
    void rejectsMinimumAboveMaximum() {
        assertThrows(IllegalArgumentException.class, () -> new Box(1, 0, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new Box(0, 0, 5, 0, 0, 4));
    }
}
