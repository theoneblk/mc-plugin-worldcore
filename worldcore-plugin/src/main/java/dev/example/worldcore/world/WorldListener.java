package dev.example.worldcore.world;

import dev.example.worldcore.service.WorldCoreService;
import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.WorldLoadEvent;

import java.util.Collection;
import java.util.Objects;
import java.util.Set;

/**
 * Creates regions as chunks load and registers worlds as they load. Both handlers run at the lowest
 * priority, so other plugins' handlers already find the region.
 */
public final class WorldListener implements Listener {

    private final WorldCoreService service;
    private final RegionScanner scanner;
    private final Set<String> ignoredWorlds;

    /**
     * Creates the listener.
     *
     * @param service the service that holds the regions
     * @param scanner scans chunks for regions
     * @param ignoredWorlds names of worlds WorldCore must not use
     */
    public WorldListener(WorldCoreService service, RegionScanner scanner, Collection<String> ignoredWorlds) {
        this.service = Objects.requireNonNull(service, "service");
        this.scanner = Objects.requireNonNull(scanner, "scanner");
        this.ignoredWorlds = Set.copyOf(Objects.requireNonNull(ignoredWorlds, "ignoredWorlds"));
    }

    /**
     * Scans a chunk that has just loaded.
     *
     * @param event the event
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onChunkLoad(ChunkLoadEvent event) {
        scanner.scan(event.getChunk());
    }

    /**
     * Registers a world that has just loaded, unless it is ignored, and scans its loaded chunks.
     *
     * @param event the event
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onWorldLoad(WorldLoadEvent event) {
        World world = event.getWorld();
        if (ignoredWorlds.contains(world.getName())) {
            return;
        }
        service.registerWorld(world.getUID(), world.getName(), world.getSeed());
        for (Chunk chunk : world.getLoadedChunks()) {
            scanner.scan(chunk);
        }
    }
}
