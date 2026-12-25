package dev.example.worldcore.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import java.util.List;
import org.bukkit.ExplosionResult;
import org.junit.jupiter.api.Test;

class ExplosionsTest {

    @Test
    void onlySomeExplosionsDestroyBlocks() {
        assertEquals(List.of(ExplosionResult.DESTROY, ExplosionResult.DESTROY_WITH_DECAY),
                Arrays.stream(ExplosionResult.values()).filter(Explosions::destroyBlocks).toList());
    }
}
