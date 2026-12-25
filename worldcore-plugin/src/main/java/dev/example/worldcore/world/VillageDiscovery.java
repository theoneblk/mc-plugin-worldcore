package dev.example.worldcore.world;

import dev.example.worldcore.api.Box;
import dev.example.worldcore.api.Region;
import dev.example.worldcore.api.SettlementSpec;
import dev.example.worldcore.api.WorldCore;
import dev.example.worldcore.geo.Chunks;
import dev.example.worldcore.service.WorldCoreService;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.Chunk;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.generator.structure.GeneratedStructure;
import org.bukkit.util.BoundingBox;

/**
 * Turns generated villages into settlements. Loaded chunks are queued, and a few are checked in each run, because
 * asking a chunk for its structures can read other chunks from disk. A chunk leaves the queue before it is
 * checked, so a failing lookup is not retried forever. Main thread only.
 */
public final class VillageDiscovery implements Listener, Runnable {

    /** The most chunks checked in one run. */
    public static final int CHECKS_PER_RUN = 8;

    /** The number of ticks between two runs. */
    public static final long PERIOD_TICKS = 10L;

    /** A chunk waiting to be checked. */
    record ChunkRef(UUID world, int chunkX, int chunkZ) {
    }

    /**
     * A generated structure of any kind.
     *
     * @param structureKey the structure's key, such as {@code minecraft:village_plains}
     * @param box the structure's bounding box, without margin
     */
    public record Village(String structureKey, Box box) {
    }

    /**
     * The settings read from the configuration.
     *
     * @param structures the keys of the structures that make settlements; empty turns discovery off
     * @param margin the blocks added on every side of a village's box
     */
    public record Settings(Set<String> structures, int margin) {

        /** The margin used when none is configured or the configured one is out of range. */
        public static final int DEFAULT_MARGIN = 8;

        /** The largest margin allowed. */
        public static final int MAX_MARGIN = 64;

        /** The structures discovered when the configuration does not list any. */
        public static final List<String> DEFAULT_STRUCTURES = List.of("minecraft:village_plains",
                "minecraft:village_desert", "minecraft:village_savanna", "minecraft:village_snowy",
                "minecraft:village_taiga");

        /**
         * Copies the structure keys.
         *
         * @throws NullPointerException if the structures are null
         */
        public Settings {
            structures = Set.copyOf(structures);
        }
    }

    /** What discovery needs from the server. Implemented with Bukkit, and by a stub in tests. */
    public interface Source {

        /**
         * Returns the name of a loaded world.
         *
         * @param world the world id
         * @return the name, or empty if the world is not loaded
         */
        Optional<String> worldName(UUID world);

        /**
         * Returns the id of the main world, the first one the server loaded.
         *
         * @return the id, or null if there is no world
         */
        UUID mainWorld();

        /**
         * Tells whether a chunk is loaded. Discovery never loads a chunk.
         *
         * @param world the world id
         * @param chunkX the chunk column
         * @param chunkZ the chunk row
         * @return true if the chunk is loaded
         */
        boolean chunkLoaded(UUID world, int chunkX, int chunkZ);

        /**
         * Lists the structures that have a piece in a loaded chunk.
         *
         * @param world the world id
         * @param chunkX the chunk column
         * @param chunkZ the chunk row
         * @return the structures found
         * @throws RuntimeException if the lookup fails
         */
        List<Village> villagesIn(UUID world, int chunkX, int chunkZ);
    }

    private final WorldCoreService service;
    private final Source source;
    private final Settings settings;
    private final Logger logger;
    private final Set<ChunkRef> queue = new LinkedHashSet<>();
    private final Set<String> reported = new HashSet<>();

    /**
     * Creates the discovery. It does nothing until chunks are queued and {@link #run()} is called.
     *
     * @param service the store that holds the settlements and ignored villages
     * @param source the server lookups
     * @param settings the structures and margin
     * @param logger receives one line for each kind of problem
     */
    public VillageDiscovery(WorldCoreService service, Source source, Settings settings, Logger logger) {
        this.service = Objects.requireNonNull(service, "service");
        this.source = Objects.requireNonNull(source, "source");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    /**
     * Queues a chunk for checking. A chunk already waiting is not added again.
     *
     * @param world the world id
     * @param chunkX the chunk column
     * @param chunkZ the chunk row
     */
    public void enqueue(UUID world, int chunkX, int chunkZ) {
        queue.add(new ChunkRef(world, chunkX, chunkZ));
    }

    /**
     * Queues every loaded chunk of a world.
     *
     * @param world the world
     */
    public void enqueueLoaded(World world) {
        for (Chunk chunk : world.getLoadedChunks()) {
            enqueue(world.getUID(), chunk.getX(), chunk.getZ());
        }
    }

    /**
     * Returns the number of chunks waiting to be checked.
     *
     * @return the queue length
     */
    public int waiting() {
        return queue.size();
    }

    /**
     * Queues a chunk when it loads.
     *
     * @param event the chunk load event
     */
    @EventHandler
    public void onChunkLoad(ChunkLoadEvent event) {
        enqueue(event.getWorld().getUID(), event.getChunk().getX(), event.getChunk().getZ());
    }

    /**
     * Queues the loaded chunks of a world when it loads.
     *
     * @param event the world load event
     */
    @EventHandler
    public void onWorldLoad(WorldLoadEvent event) {
        enqueueLoaded(event.getWorld());
    }

    /** Checks up to {@link #CHECKS_PER_RUN} chunks. Chunks of unloaded or inactive worlds are dropped for free. */
    @Override
    public void run() {
        int budget = CHECKS_PER_RUN;
        while (budget > 0 && !queue.isEmpty()) {
            ChunkRef chunk = queue.iterator().next();
            queue.remove(chunk);
            if (!usable(chunk)) {
                continue;
            }
            budget--;
            check(chunk);
        }
    }

    private boolean usable(ChunkRef chunk) {
        return source.worldName(chunk.world()).isPresent()
                && service.isWorldActive(chunk.world())
                && source.chunkLoaded(chunk.world(), chunk.chunkX(), chunk.chunkZ());
    }

    private void check(ChunkRef chunk) {
        List<Village> found;
        try {
            found = source.villagesIn(chunk.world(), chunk.chunkX(), chunk.chunkZ());
        } catch (RuntimeException e) {
            reportOnce("lookup", "A village lookup failed; that chunk is not checked again.", e);
            return;
        }
        for (Village village : found) {
            if (settings.structures().contains(village.structureKey())) {
                discover(chunk.world(), village);
            }
        }
    }

    private void discover(UUID world, Village village) {
        Box box = village.box();
        int chunkX = Chunks.centreChunk(box.minX(), box.maxX());
        int chunkZ = Chunks.centreChunk(box.minZ(), box.maxZ());
        if (service.isVillageIgnored(world, chunkX, chunkZ)) {
            return;
        }
        boolean mainWorld = world.equals(source.mainWorld());
        String worldName = source.worldName(world).orElse("");
        String id = VillageNames.idOf(village.structureKey(), mainWorld ? "" : worldName, chunkX, chunkZ);
        int margin = settings.margin();
        Box settlement = new Box(box.minX() - margin, box.minY() - margin, box.minZ() - margin,
                box.maxX() + margin, box.maxY() + margin, box.maxZ() + margin);
        if (chunkCount(settlement) > SettlementSpec.MAX_CHUNKS) {
            reportOnce("size:" + id, "Village " + id + " is too large to be a settlement and was skipped.", null);
            return;
        }
        if (overlapsSettlement(world, settlement)) {
            return;
        }
        List<String> names = new ArrayList<>();
        for (Region settlementRegion : service.settlements()) {
            names.add(settlementRegion.name());
        }
        service.saveOverlay(null, world, VillageNames.nameFor(id, names), WorldCore.SETTLEMENT, settlement,
                Region.OWNER_WORLDCORE, 0);
    }

    private boolean overlapsSettlement(UUID world, Box settlement) {
        for (Region overlay : service.overlaysOf(world)) {
            if (WorldCore.SETTLEMENT.equals(overlay.type()) && overlay.bounds().intersects(settlement)) {
                return true;
            }
        }
        return false;
    }

    private static long chunkCount(Box box) {
        long chunksX = (long) Chunks.chunkOf(box.maxX()) - Chunks.chunkOf(box.minX()) + 1L;
        long chunksZ = (long) Chunks.chunkOf(box.maxZ()) - Chunks.chunkOf(box.minZ()) + 1L;
        return Math.max(chunksX, chunksZ);
    }

    private void reportOnce(String kind, String message, Throwable cause) {
        if (reported.add(kind)) {
            if (cause == null) {
                logger.warning(message);
            } else {
                logger.warning(message + " " + cause);
            }
        }
    }

    /**
     * Turns a configured structure entry into a key. An entry without a namespace means {@code minecraft}.
     *
     * @param entry the configured text
     * @return the key, or empty if the text is not a valid key
     */
    public static Optional<String> structureKey(String entry) {
        String key = entry.contains(":") ? entry : "minecraft:" + entry;
        NamespacedKey parsed = NamespacedKey.fromString(key);
        return parsed == null ? Optional.empty() : Optional.of(parsed.toString());
    }

    /**
     * Returns the margin to use: the configured whole number if it is from 0 to 64. A missing value gives 8
     * silently; any other value gives 8 with a warning.
     *
     * @param configured the value read from the configuration, or null if it is missing
     * @param logger receives the warning
     * @return the margin
     */
    public static int margin(Object configured, Logger logger) {
        if (configured == null) {
            return Settings.DEFAULT_MARGIN;
        }
        if (configured instanceof Integer value && value >= 0 && value <= Settings.MAX_MARGIN) {
            return value;
        }
        logger.warning("settlements.margin must be a whole number from 0 to " + Settings.MAX_MARGIN + "; using "
                + Settings.DEFAULT_MARGIN);
        return Settings.DEFAULT_MARGIN;
    }

    /**
     * Returns the server backed source of lookups.
     *
     * @param server the server
     * @return the source
     */
    public static Source bukkit(Server server) {
        return new BukkitSource(server);
    }

    /** Reads structures and chunks through the server. */
    private record BukkitSource(Server server) implements Source {

        @Override
        public Optional<String> worldName(UUID world) {
            World found = server.getWorld(world);
            return found == null ? Optional.empty() : Optional.of(found.getName());
        }

        @Override
        public UUID mainWorld() {
            List<World> worlds = server.getWorlds();
            return worlds.isEmpty() ? null : worlds.getFirst().getUID();
        }

        @Override
        public boolean chunkLoaded(UUID world, int chunkX, int chunkZ) {
            World found = server.getWorld(world);
            return found != null && found.isChunkLoaded(chunkX, chunkZ);
        }

        @Override
        public List<Village> villagesIn(UUID world, int chunkX, int chunkZ) {
            World found = server.getWorld(world);
            if (found == null) {
                return List.of();
            }
            List<Village> villages = new ArrayList<>();
            for (GeneratedStructure structure : found.getStructures(chunkX, chunkZ)) {
                NamespacedKey key = RegistryAccess.registryAccess().getRegistry(RegistryKey.STRUCTURE)
                        .getKey(structure.getStructure());
                if (key != null) {
                    villages.add(new Village(key.toString(), toBox(structure.getBoundingBox())));
                }
            }
            return villages;
        }

        private static Box toBox(BoundingBox box) {
            return new Box((int) box.getMinX(), (int) box.getMinY(), (int) box.getMinZ(),
                    (int) box.getMaxX(), (int) box.getMaxY(), (int) box.getMaxZ());
        }
    }
}
