package dev.example.worldcore.world;

import dev.example.worldcore.api.Explosions;
import dev.example.worldcore.service.PlacedBlockStore;
import java.util.List;
import java.util.concurrent.Executor;
import org.bukkit.ExplosionResult;
import org.bukkit.block.Block;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;

/** Tells the {@link PlacedBlockStore} what happens to blocks. */
public final class PlacedBlockListener implements Listener {

    private final PlacedBlockStore store;
    private final Executor nextTick;
    private boolean scheduled;

    /**
     * @param store the blocks
     * @param nextTick runs a task on the main thread after the current event
     */
    public PlacedBlockListener(PlacedBlockStore store, Executor nextTick) {
        this.store = store;
        this.nextTick = nextTick;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        store.placed(event.getBlockPlaced());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        destroyed(List.of(event.getBlock()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBurn(BlockBurnEvent event) {
        destroyed(List.of(event.getBlock()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        exploded(event.getExplosionResult(), event.blockList());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        exploded(event.getExplosionResult(), event.blockList());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onExtend(BlockPistonExtendEvent event) {
        store.moved(event.getBlocks(), event.getDirection());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onRetract(BlockPistonRetractEvent event) {
        store.moved(event.getBlocks(), event.getDirection());
    }

    private void exploded(ExplosionResult result, List<Block> blocks) {
        if (Explosions.destroyBlocks(result)) {
            destroyed(blocks);
        }
    }

    private void destroyed(List<Block> blocks) {
        blocks.forEach(store::destroyed);
        if (!scheduled) {
            scheduled = true;
            nextTick.execute(() -> {
                scheduled = false;
                store.forgetDestroyed();
            });
        }
    }
}
