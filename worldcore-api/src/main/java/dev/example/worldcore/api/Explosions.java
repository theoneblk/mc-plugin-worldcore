package dev.example.worldcore.api;

import org.bukkit.ExplosionResult;

/** Tells what an explosion does. */
public final class Explosions {

    private Explosions() {
    }

    /**
     * Whether the explosion destroys the blocks that its event lists. Wind charges and the like list blocks that
     * they only trigger.
     */
    public static boolean destroyBlocks(ExplosionResult result) {
        return switch (result) {
            case DESTROY, DESTROY_WITH_DECAY -> true;
            case KEEP, TRIGGER_BLOCK -> false;
        };
    }
}
