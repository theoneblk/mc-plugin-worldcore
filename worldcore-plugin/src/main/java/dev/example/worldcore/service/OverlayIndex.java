package dev.example.worldcore.service;

import dev.example.worldcore.api.Box;
import dev.example.worldcore.api.Region;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * The overlays of every world, indexed by the chunk columns their boxes touch. Each chunk lists its overlays
 * in overlay order: higher priority first, then smaller volume, then earlier creation, then smaller id.
 *
 * <p>Boxes must span at most 256 chunk columns in x and in z, as {@link dev.example.worldcore.api.SettlementSpec}
 * enforces, so that adding one stays cheap. Main thread only.
 */
final class OverlayIndex {

    /** The overlay order: priority, then volume, then creation time, then id. */
    static final Comparator<Region> ORDER = Comparator.<Region>comparingInt(Region::priority).reversed()
            .thenComparing(OverlayIndex::volume)
            .thenComparingLong(Region::createdAt)
            .thenComparing(Region::id);

    private static final int CHUNK_SHIFT = 4;
    private static final List<Region> NONE = List.of();

    private final Map<UUID, Map<Long, List<Region>>> chunksByWorld = new HashMap<>();
    private final Map<UUID, Region> byId = new HashMap<>();

    /**
     * Adds an overlay.
     *
     * @param overlay the overlay; its id must not be indexed yet
     * @throws IllegalStateException if an overlay with the id is already indexed
     */
    void add(Region overlay) {
        Objects.requireNonNull(overlay, "overlay");
        if (byId.containsKey(overlay.id())) {
            throw new IllegalStateException("Overlay " + overlay.id() + " is already indexed");
        }
        byId.put(overlay.id(), overlay);
        link(overlay);
    }

    /**
     * Removes an overlay.
     *
     * @param id the overlay id
     * @return true if an overlay with the id was removed
     */
    boolean remove(UUID id) {
        Region old = byId.remove(Objects.requireNonNull(id, "id"));
        if (old == null) {
            return false;
        }
        unlink(old);
        return true;
    }

    /**
     * Replaces an indexed overlay with a changed one of the same id.
     *
     * @param overlay the new overlay
     * @throws IllegalStateException if no overlay with its id is indexed
     */
    void replace(Region overlay) {
        Objects.requireNonNull(overlay, "overlay");
        Region old = byId.get(overlay.id());
        if (old == null) {
            throw new IllegalStateException("Overlay " + overlay.id() + " is not indexed");
        }
        unlink(old);
        byId.put(overlay.id(), overlay);
        link(overlay);
    }

    /**
     * Returns an indexed overlay by id.
     *
     * @param id the overlay id
     * @return the overlay, empty if none has the id
     */
    Optional<Region> get(UUID id) {
        return Optional.ofNullable(byId.get(id));
    }

    /**
     * Lists every indexed overlay, in no particular order.
     *
     * @return an unmodifiable collection
     */
    Collection<Region> all() {
        return Collections.unmodifiableCollection(byId.values());
    }

    /**
     * Lists the overlays of a world in overlay order, whatever their owner.
     *
     * @param world the world id
     * @return an unmodifiable list, possibly empty
     */
    List<Region> inWorld(UUID world) {
        List<Region> found = new ArrayList<>();
        for (Region overlay : byId.values()) {
            if (overlay.world().equals(world)) {
                found.add(overlay);
            }
        }
        found.sort(ORDER);
        return Collections.unmodifiableList(found);
    }

    /**
     * Lists the overlays that contain a block and pass the check, in overlay order. Returns a shared empty list
     * when there are none.
     *
     * @param world the world id
     * @param x the block x coordinate
     * @param y the block y coordinate
     * @param z the block z coordinate
     * @param active tells whether an overlay may be listed, such as whether its owner is active
     * @return an unmodifiable list, possibly empty
     */
    List<Region> at(UUID world, int x, int y, int z, Predicate<Region> active) {
        Map<Long, List<Region>> chunks = chunksByWorld.get(world);
        if (chunks == null) {
            return NONE;
        }
        List<Region> bucket = chunks.get(chunkKey(x >> CHUNK_SHIFT, z >> CHUNK_SHIFT));
        if (bucket == null) {
            return NONE;
        }
        List<Region> found = null;
        for (int i = 0; i < bucket.size(); i++) {
            Region overlay = bucket.get(i);
            if (overlay.bounds().contains(x, y, z) && active.test(overlay)) {
                if (found == null) {
                    found = new ArrayList<>();
                }
                found.add(overlay);
            }
        }
        return found == null ? NONE : Collections.unmodifiableList(found);
    }

    private void link(Region overlay) {
        Map<Long, List<Region>> chunks = chunksByWorld.computeIfAbsent(overlay.world(), key -> new HashMap<>());
        Box box = overlay.bounds();
        for (int cx = box.minX() >> CHUNK_SHIFT; cx <= box.maxX() >> CHUNK_SHIFT; cx++) {
            for (int cz = box.minZ() >> CHUNK_SHIFT; cz <= box.maxZ() >> CHUNK_SHIFT; cz++) {
                List<Region> bucket = chunks.computeIfAbsent(chunkKey(cx, cz), key -> new ArrayList<>());
                int position = Collections.binarySearch(bucket, overlay, ORDER);
                bucket.add(position < 0 ? -position - 1 : position, overlay);
            }
        }
    }

    private void unlink(Region overlay) {
        Map<Long, List<Region>> chunks = chunksByWorld.get(overlay.world());
        Box box = overlay.bounds();
        for (int cx = box.minX() >> CHUNK_SHIFT; cx <= box.maxX() >> CHUNK_SHIFT; cx++) {
            for (int cz = box.minZ() >> CHUNK_SHIFT; cz <= box.maxZ() >> CHUNK_SHIFT; cz++) {
                long key = chunkKey(cx, cz);
                List<Region> bucket = chunks.get(key);
                int position = Collections.binarySearch(bucket, overlay, ORDER);
                bucket.remove(position);
                if (bucket.isEmpty()) {
                    chunks.remove(key);
                }
            }
        }
        if (chunks.isEmpty()) {
            chunksByWorld.remove(overlay.world());
        }
    }

    private static long chunkKey(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL);
    }

    /** The volume in blocks, exact for every box. */
    private static BigInteger volume(Region region) {
        Box box = region.bounds();
        return BigInteger.valueOf((long) box.maxX() - box.minX() + 1)
                .multiply(BigInteger.valueOf((long) box.maxY() - box.minY() + 1))
                .multiply(BigInteger.valueOf((long) box.maxZ() - box.minZ() + 1));
    }
}
