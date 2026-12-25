package dev.example.worldcore.service;

import dev.example.worldcore.api.Box;
import dev.example.worldcore.api.Key;
import dev.example.worldcore.api.Region;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OverlayIndexTest {

    private static final UUID WORLD = UUID.randomUUID();
    private static final Key TYPE = new Key("alpha", "zone");
    private static final int OVERLAYS = 200;
    private static final int POINTS = 20_000;

    @Test
    void lookupsMatchASortedLinearScanThroughRandomAddsRemovalsAndReplacements() {
        Random random = new Random(20_260_101L);
        OverlayIndex index = new OverlayIndex();
        Map<UUID, Region> expected = new HashMap<>();
        for (int i = 0; i < OVERLAYS; i++) {
            Region overlay = randomOverlay(random, new UUID(random.nextLong(), random.nextLong()));
            index.add(overlay);
            expected.put(overlay.id(), overlay);
        }
        assertSameAsScan(index, expected, random);

        for (int i = 0; i < 60; i++) {
            UUID id = pick(expected, random);
            assertTrue(index.remove(id));
            expected.remove(id);
        }
        assertFalse(index.remove(UUID.randomUUID()));
        assertSameAsScan(index, expected, random);

        for (int i = 0; i < 60; i++) {
            Region old = expected.get(pick(expected, random));
            Region moved = randomOverlay(random, old.id());
            index.replace(moved);
            expected.put(old.id(), moved);
        }
        assertSameAsScan(index, expected, random);
    }

    @Test
    void addingTheSameIdTwiceOrReplacingAnUnknownIdIsRefused() {
        OverlayIndex index = new OverlayIndex();
        Region overlay = randomOverlay(new Random(1L), UUID.randomUUID());
        index.add(overlay);

        assertThrows(IllegalStateException.class, () -> index.add(overlay));
        assertThrows(IllegalStateException.class, () -> index.replace(randomOverlay(new Random(2L), UUID.randomUUID())));
        assertEquals(overlay, index.get(overlay.id()).orElseThrow());
    }

    private static void assertSameAsScan(OverlayIndex index, Map<UUID, Region> expected, Random random) {
        List<Region> all = new ArrayList<>(expected.values());
        for (int point = 0; point < POINTS; point++) {
            int x = random.nextInt(1_200) - 600;
            int y = random.nextInt(420) - 100;
            int z = random.nextInt(1_200) - 600;
            List<Region> wanted = all.stream()
                    .filter(overlay -> overlay.bounds().contains(x, y, z))
                    .sorted(OverlayIndex.ORDER)
                    .toList();
            assertEquals(wanted, index.at(WORLD, x, y, z, overlay -> true), "at " + x + " " + y + " " + z);
            List<Region> activeOnly = wanted.stream().filter(overlay -> overlay.priority() > 0).toList();
            assertEquals(activeOnly, index.at(WORLD, x, y, z, overlay -> overlay.priority() > 0));
        }
    }

    private static UUID pick(Map<UUID, Region> expected, Random random) {
        List<UUID> keys = new ArrayList<>(expected.keySet());
        return keys.get(random.nextInt(keys.size()));
    }

    private static Region randomOverlay(Random random, UUID id) {
        boolean huge = random.nextInt(10) == 0;
        int minX = huge ? -2_000 + random.nextInt(2_000) : random.nextInt(600) - 300;
        int minZ = huge ? -2_000 + random.nextInt(2_000) : random.nextInt(600) - 300;
        int spanX = huge ? random.nextInt(1_500) : random.nextInt(80);
        int spanZ = huge ? random.nextInt(1_500) : random.nextInt(80);
        int minY = random.nextInt(260) - 64;
        int spanY = random.nextInt(200);
        Box box = new Box(minX, minY, minZ, minX + spanX, minY + spanY, minZ + spanZ);
        return new Region(id, WORLD, true, "Overlay " + id, TYPE, "alpha", box, random.nextInt(4),
                random.nextInt(40));
    }
}
