package dev.example.worldcore.service;

import dev.example.worldcore.api.Box;
import dev.example.worldcore.api.Key;
import dev.example.worldcore.api.Region;
import dev.example.worldcore.geo.Cell;
import dev.example.worldcore.geo.Partition;
import dev.example.worldcore.storage.RegionRow;
import dev.example.worldcore.storage.Snapshot;
import dev.example.worldcore.storage.WorldRow;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * In-memory index of worlds and region records. Main thread only, so no locks.
 *
 * <p>Base regions are indexed by cell, and each entry holds the ready-made region of the surviving
 * record. A lookup therefore costs one map read and no database work.
 */
final class RegionStore {

    /** Bounds for a record that has no cell, covering every column and the full height. */
    private static final Box UNPLACED_BOUNDS = new Box(Integer.MIN_VALUE, -2048, Integer.MIN_VALUE,
            Integer.MAX_VALUE, 2047, Integer.MAX_VALUE);

    private static final Comparator<Region> BY_NAME = Comparator.comparing(Region::name)
            .thenComparing(region -> region.id().toString());

    private final Map<UUID, WorldRow> worlds = new HashMap<>();
    private final Map<UUID, Partition> partitions = new HashMap<>();
    private final Map<UUID, RegionRow> records = new HashMap<>();
    private final Map<UUID, Optional<Region>> regionsById = new HashMap<>();
    private final Map<UUID, Map<Cell, Optional<Region>>> cells = new HashMap<>();
    private final Map<UUID, List<Region>> baseByWorld = new HashMap<>();
    private final Map<UUID, Set<String>> takenNames = new HashMap<>();
    private final OverlayIndex overlays = new OverlayIndex();
    /** The bounds of every surviving base region: the union of the cells that resolve to it. */
    private final Map<UUID, Box> unionBounds = new HashMap<>();

    /**
     * Loads the worlds and region records of a snapshot.
     *
     * @param snapshot the stored rows
     * @throws IllegalArgumentException if a stored row is invalid
     */
    RegionStore(Snapshot snapshot) {
        for (WorldRow row : snapshot.worlds()) {
            saveWorld(row);
        }
        for (RegionRow row : snapshot.regions()) {
            if (row.box() != null) {
                overlays.add(overlayOf(row));
            } else {
                records.put(row.id(), row);
            }
        }
        rebuild();
    }

    /**
     * Replaces a base record and rebuilds every index from the records, so the cell lookup, the names and the
     * base list agree again. Used by the administrator edits, which are rare.
     *
     * @param row the changed record, which must be a base record already known to the store
     */
    void replaceRecord(RegionRow row) {
        records.put(row.id(), row);
        rebuild();
    }

    /** Returns the stored base record of an id, or null if the id is unknown or an overlay. */
    RegionRow record(UUID id) {
        return records.get(id);
    }

    /** Clears every derived index and indexes all base records again. */
    private void rebuild() {
        regionsById.clear();
        cells.clear();
        baseByWorld.clear();
        takenNames.clear();
        unionBounds.clear();
        for (RegionRow row : records.values()) {
            Optional<RegionRow> survivor = surviving(row);
            if (placed(row) && survivor.isPresent() && partitions.containsKey(row.world())) {
                Box cell = partitions.get(row.world()).bounds(new Cell(row.cellX(), row.cellZ()));
                unionBounds.merge(survivor.get().id(), cell, RegionStore::union);
            }
        }
        for (RegionRow row : records.values()) {
            index(row, surviving(row).map(this::regionOf));
        }
    }

    private static Box union(Box a, Box b) {
        return new Box(Math.min(a.minX(), b.minX()), Math.min(a.minY(), b.minY()), Math.min(a.minZ(), b.minZ()),
                Math.max(a.maxX(), b.maxX()), Math.max(a.maxY(), b.maxY()), Math.max(a.maxZ(), b.maxZ()));
    }

    /** Returns the stored row of a world, or null if the world is unknown. */
    WorldRow world(UUID id) {
        return worlds.get(id);
    }

    /** Returns every stored world row, in no particular order. */
    List<WorldRow> worldRows() {
        return new ArrayList<>(worlds.values());
    }

    /** Stores a world row and makes sure its partition exists. The seed and cell size never change. */
    void saveWorld(WorldRow row) {
        worlds.put(row.id(), row);
        partitions.putIfAbsent(row.id(), new Partition(row.seed(), row.cellSize()));
    }

    /** Returns the partition of a known world, or null. */
    Partition partition(UUID world) {
        return partitions.get(world);
    }

    /** Tells whether a record exists at a cell, merged or not. */
    boolean hasCell(UUID world, Cell cell) {
        Map<Cell, Optional<Region>> own = cells.get(world);
        return own != null && own.containsKey(cell);
    }

    /** Returns the surviving region at a cell, empty if there is no record or it does not resolve. */
    Optional<Region> atCell(UUID world, Cell cell) {
        Map<Cell, Optional<Region>> own = cells.get(world);
        return own == null ? Optional.empty() : own.getOrDefault(cell, Optional.empty());
    }

    /** Returns the surviving region of a record id, empty if unknown or it does not resolve. */
    Optional<Region> byId(UUID id) {
        return regionsById.getOrDefault(id, Optional.empty());
    }

    /** Returns the base regions of a world, sorted by name, without merged records. */
    List<Region> baseRegions(UUID world) {
        List<Region> own = baseByWorld.get(world);
        if (own == null) {
            return List.of();
        }
        List<Region> sorted = new ArrayList<>(own);
        sorted.sort(BY_NAME);
        return Collections.unmodifiableList(sorted);
    }

    /** Returns the ids of every record, merged or not, whose surviving region has this id. */
    Set<UUID> idsResolvingTo(UUID survivor) {
        Set<UUID> ids = new HashSet<>();
        for (Map.Entry<UUID, Optional<Region>> entry : regionsById.entrySet()) {
            if (entry.getValue().isPresent() && entry.getValue().get().id().equals(survivor)) {
                ids.add(entry.getKey());
            }
        }
        return ids;
    }

    /** Tells whether a region name is already used in a world, ignoring case. */
    boolean nameTaken(UUID world, String name) {
        Set<String> own = takenNames.get(world);
        return own != null && own.contains(name.toLowerCase(Locale.ROOT));
    }

    /**
     * Adds a new record that is not merged, and returns its region.
     *
     * @param row the record
     * @return the region of the record
     */
    Region add(RegionRow row) {
        records.put(row.id(), row);
        Region region = regionOf(row);
        index(row, Optional.of(region));
        return region;
    }

    /** Follows merged records to the survivor. Returns empty on a loop or a missing survivor. */
    private Optional<RegionRow> surviving(RegionRow start) {
        RegionRow current = start;
        Set<UUID> seen = new HashSet<>();
        while (current.mergedInto() != null) {
            if (!seen.add(current.id())) {
                return Optional.empty();
            }
            current = records.get(current.mergedInto());
            if (current == null) {
                return Optional.empty();
            }
        }
        return Optional.of(current);
    }

    /** Returns the overlay with an id, empty if there is none. Overlays are found whatever their owner. */
    Optional<Region> overlay(UUID id) {
        return overlays.get(id);
    }

    /** Adds an overlay. Its id must not be indexed yet. */
    void addOverlay(Region region) {
        overlays.add(region);
    }

    /** Replaces an indexed overlay with a changed region of the same id. */
    void replaceOverlay(Region region) {
        overlays.replace(region);
    }

    /** Removes an overlay, if it is indexed. */
    void removeOverlay(UUID id) {
        overlays.remove(id);
    }

    /** Lists the overlays that contain a block and pass the check, in overlay order. */
    List<Region> overlaysAt(UUID world, int x, int y, int z, Predicate<Region> active) {
        return overlays.at(world, x, y, z, active);
    }

    /** Lists the overlays of a world in overlay order, whatever their owner. */
    List<Region> overlaysOf(UUID world) {
        return overlays.inWorld(world);
    }

    /** Lists every overlay of every world, in no particular order. */
    Collection<Region> allOverlays() {
        return overlays.all();
    }

    /** Returns the owners of the overlays, sorted, each once. */
    Set<String> overlayOwners() {
        Set<String> owners = new TreeSet<>();
        for (Region overlay : overlays.all()) {
            owners.add(overlay.owner());
        }
        return owners;
    }

    /** Puts one record into every index. */
    private void index(RegionRow row, Optional<Region> resolved) {
        regionsById.put(row.id(), resolved);
        if (row.mergedInto() == null) {
            takenNames.computeIfAbsent(row.world(), key -> new HashSet<>())
                    .add(row.name().toLowerCase(Locale.ROOT));
        }
        if (placed(row)) {
            Cell cell = new Cell(row.cellX(), row.cellZ());
            cells.computeIfAbsent(row.world(), key -> new HashMap<>()).put(cell, resolved);
            if (row.mergedInto() == null) {
                baseByWorld.computeIfAbsent(row.world(), key -> new ArrayList<>())
                        .add(resolved.orElseThrow());
            }
        }
    }

    private static Region overlayOf(RegionRow row) {
        return new Region(row.id(), row.world(), true, row.name(), Key.parse(row.type()),
                row.owner(), row.box(), row.priority(), row.createdAt());
    }

    private Region regionOf(RegionRow row) {
        boolean base = placed(row);
        Box bounds = base && partitions.containsKey(row.world())
                ? unionBounds.getOrDefault(row.id(), partitions.get(row.world()).bounds(new Cell(row.cellX(), row.cellZ())))
                : UNPLACED_BOUNDS;
        return new Region(row.id(), row.world(), !base, row.name(), Key.parse(row.type()),
                row.owner(), bounds, 0, row.createdAt());
    }

    private static boolean placed(RegionRow row) {
        return row.cellX() != null && row.cellZ() != null;
    }
}
