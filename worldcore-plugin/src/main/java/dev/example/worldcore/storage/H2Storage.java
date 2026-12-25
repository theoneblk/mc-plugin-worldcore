package dev.example.worldcore.storage;

import dev.example.worldcore.api.Box;
import dev.example.worldcore.api.Database;
import dev.example.worldcore.api.StorageException;

import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * File-backed H2 storage using a single connection. Methods are synchronized so that a batch
 * never overlaps startup or shutdown.
 */
public final class H2Storage implements Storage {

    private static final String UPSERT_WORLD =
            "MERGE INTO world (id, name, seed, cell_size, active) KEY (id) VALUES (?, ?, ?, ?, ?)";

    private static final String UPSERT_REGION =
            "MERGE INTO region (id, world, cell_x, cell_z, name, type, owner, created_at, merged_into, "
                    + "min_x, min_y, min_z, max_x, max_y, max_z, priority) "
                    + "KEY (id) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    private static final String DELETE_REGION = "DELETE FROM region WHERE id = ?";

    private static final String UPSERT_PROPERTY =
            "MERGE INTO property (target, namespace, name, value_type, stored_value, written_at) "
                    + "KEY (target, namespace, name) VALUES (?, ?, ?, ?, ?, ?)";

    private static final String DELETE_PROPERTY =
            "DELETE FROM property WHERE target = ? AND namespace = ? AND name = ?";

    private static final String UPSERT_CONDITION =
            "MERGE INTO region_condition (region, namespace, name, stored_value, since) "
                    + "KEY (region, namespace, name) VALUES (?, ?, ?, ?, ?)";

    private static final String DELETE_CONDITION =
            "DELETE FROM region_condition WHERE region = ? AND namespace = ? AND name = ?";

    private static final String UPSERT_TAG =
            "MERGE INTO region_tag (region, tag) KEY (region, tag) VALUES (?, ?)";

    private static final String DELETE_TAG = "DELETE FROM region_tag WHERE region = ? AND tag = ?";

    private static final String HISTORY_KEY_EXISTS =
            "SELECT 1 FROM history WHERE idempotency_key = ?";

    private static final String INSERT_HISTORY =
            "INSERT INTO history (target, type, happened_at, detail, idempotency_key) VALUES (?, ?, ?, ?, ?)";

    private final Database database;
    /** Absolute path of the database file without extension. */
    private final Path databasePath;

    /**
     * Opens the database at the path, creating it if it is new.
     *
     * @param databasePath path without extension; H2 appends {@code .mv.db}
     * @throws StorageException if the database cannot be opened
     */
    public H2Storage(Path databasePath) throws StorageException {
        this.databasePath = databasePath.toAbsolutePath();
        this.database = Database.open(this.databasePath, Schema.TABLES, Schema.UPGRADES);
    }

    @Override
    public void backUpTo(Path file) throws StorageException {
        database.backUpTo(file);
    }

    @Override
    public Path backupFolder() {
        // Beside the data folder: plugins/WorldCore/backups for plugins/WorldCore/data/worldcore.
        return databasePath.getParent().resolveSibling("backups");
    }

    @Override
    public synchronized Snapshot loadAll() throws StorageException {
        List<WorldRow> worlds = new ArrayList<>();
        List<RegionRow> regions = new ArrayList<>();
        List<PropertyRow> properties = new ArrayList<>();
        List<ConditionRow> conditions = new ArrayList<>();
        List<TagRow> tags = new ArrayList<>();
        Set<String> historyNamespaces = new HashSet<>();
        List<IgnoredVillageRow> villages = new ArrayList<>();
        List<PlacedBlockRow> placedBlocks = new ArrayList<>();
        List<PlayerRow> players = new ArrayList<>();
        try {
            database.query("SELECT id, name, seed, cell_size, active FROM world",
                    rs -> worlds.add(new WorldRow(rs.getObject(1, UUID.class), rs.getString(2),
                            rs.getLong(3), rs.getInt(4), rs.getBoolean(5))));
            database.query("SELECT id, world, cell_x, cell_z, name, type, owner, created_at, merged_into, "
                    + "min_x, min_y, min_z, max_x, max_y, max_z, priority FROM region",
                    rs -> regions.add(regionRow(rs)));
            database.query("SELECT target, namespace, name, value_type, stored_value, written_at FROM property",
                    rs -> properties.add(new PropertyRow(
                            new PropertyId(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3)),
                            rs.getString(4), rs.getString(5), rs.getLong(6))));
            database.query("SELECT region, namespace, name, stored_value, since FROM region_condition",
                    rs -> conditions.add(new ConditionRow(
                            new ConditionId(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3)),
                            rs.getString(4), rs.getLong(5))));
            database.query("SELECT region, tag FROM region_tag",
                    rs -> tags.add(new TagRow(rs.getObject(1, UUID.class), rs.getString(2))));
            database.query("SELECT DISTINCT type FROM history", rs -> {
                String type = rs.getString(1);
                int colon = type.indexOf(':');
                if (colon > 0) {
                    historyNamespaces.add(type.substring(0, colon));
                }
            });
            database.query("SELECT world, chunk_x, chunk_z FROM ignored_village",
                    rs -> villages.add(new IgnoredVillageRow(rs.getObject(1, UUID.class), rs.getInt(2), rs.getInt(3))));
            database.query("SELECT world, x, y, z FROM placed_block", rs -> placedBlocks.add(
                    new PlacedBlockRow(rs.getObject(1, UUID.class), rs.getInt(2), rs.getInt(3), rs.getInt(4))));
            database.query("SELECT id, name, since FROM player ORDER BY since",
                    rs -> players.add(new PlayerRow(rs.getObject(1, UUID.class), rs.getString(2), rs.getLong(3))));
        } catch (SQLException e) {
            throw new StorageException("Could not read WorldCore data", e);
        }
        return new Snapshot(worlds, regions, properties, conditions, tags, historyNamespaces, villages, players, placedBlocks);
    }

    @Override
    public synchronized void write(Batch batch) throws StorageException {
        try {
            database.inTransaction(connection -> upsertAll(batch));
        } catch (SQLException e) {
            throw new StorageException("Could not write WorldCore data; the batch was rolled back", e);
        }
    }

    private void upsertAll(Batch batch) throws SQLException {
        database.batch(UPSERT_WORLD, batch.worlds().values(), row -> new Object[] {
                row.id(), row.name(), row.seed(), row.cellSize(), row.active()});
        upsertOrDelete(batch.regions(), UPSERT_REGION, H2Storage::regionValues, DELETE_REGION, id -> new Object[] {id});
        upsertOrDelete(batch.properties(), UPSERT_PROPERTY, row -> new Object[] {row.id().target(),
                row.id().namespace(), row.id().name(), row.valueType(), row.value(), row.writtenAt()},
                DELETE_PROPERTY, id -> new Object[] {id.target(), id.namespace(), id.name()});
        upsertOrDelete(batch.conditions(), UPSERT_CONDITION, row -> new Object[] {row.id().region(),
                row.id().namespace(), row.id().name(), row.value(), row.since()},
                DELETE_CONDITION, id -> new Object[] {id.region(), id.namespace(), id.name()});
        addOrDelete(batch.tags(), UPSERT_TAG, DELETE_TAG, row -> new Object[] {row.region(), row.tag()});
        insertHistory(batch.history());
        database.batch("MERGE INTO ignored_village (world, chunk_x, chunk_z) KEY (world, chunk_x, chunk_z) "
                + "VALUES (?, ?, ?)", batch.villages(), row -> new Object[] {row.world(), row.chunkX(), row.chunkZ()});
        database.batch("MERGE INTO player (id, name, since) KEY (id) VALUES (?, ?, ?)", batch.players(),
                row -> new Object[] {row.id(), row.name(), row.since()});
        addOrDelete(batch.placedBlocks(), "MERGE INTO placed_block (world, x, y, z) KEY (world, x, y, z) VALUES (?, ?, ?, ?)",
                "DELETE FROM placed_block WHERE world = ? AND x = ? AND y = ? AND z = ?",
                row -> new Object[] {row.world(), row.x(), row.y(), row.z()});
    }

    /** Stores the rows that are there, and then deletes those that are not. */
    private <K, V> void upsertOrDelete(Map<K, Optional<V>> changes, String upsert, Function<V, Object[]> row,
            String delete, Function<K, Object[]> key) throws SQLException {
        database.batch(upsert, changes.values().stream().flatMap(Optional::stream).toList(), row);
        database.batch(delete, changes.entrySet().stream().filter(change -> change.getValue().isEmpty())
                .map(Map.Entry::getKey).toList(), key);
    }

    /** Stores the rows marked true, and then deletes the others. */
    private <T> void addOrDelete(Map<T, Boolean> changes, String add, String delete, Function<T, Object[]> values)
            throws SQLException {
        database.batch(add, changes.keySet().stream().filter(changes::get).toList(), values);
        database.batch(delete, changes.keySet().stream().filter(row -> !changes.get(row)).toList(), values);
    }

    private static Object[] regionValues(RegionRow row) {
        Box box = row.box();
        return new Object[] {row.id(), row.world(), row.cellX(), row.cellZ(), row.name(), row.type(), row.owner(),
                row.createdAt(), row.mergedInto(),
                box == null ? null : box.minX(), box == null ? null : box.minY(), box == null ? null : box.minZ(),
                box == null ? null : box.maxX(), box == null ? null : box.maxY(), box == null ? null : box.maxZ(),
                row.priority()};
    }

    /**
     * Reads one region row. A row must be a base region with cells and no box, or an overlay with a whole box
     * and no cells.
     */
    private static RegionRow regionRow(ResultSet rs) throws SQLException, StorageException {
        UUID id = rs.getObject(1, UUID.class);
        Integer cellX = rs.getObject(3, Integer.class);
        Integer cellZ = rs.getObject(4, Integer.class);
        Integer[] bounds = new Integer[6];
        boolean anyBound = false;
        for (int i = 0; i < 6; i++) {
            bounds[i] = rs.getObject(10 + i, Integer.class);
            anyBound |= bounds[i] != null;
        }
        boolean hasCells = cellX != null || cellZ != null;
        if (!hasCells && !anyBound) {
            throw new StorageException("Region " + id + " has neither cells nor a box");
        }
        if (hasCells && anyBound) {
            throw new StorageException("Region " + id + " has both cells and a box");
        }
        if (cellX != null && cellZ == null || cellX == null && cellZ != null) {
            throw new StorageException("Region " + id + " has an incomplete cell");
        }
        Box box = null;
        if (anyBound) {
            for (Integer bound : bounds) {
                if (bound == null) {
                    throw new StorageException("Region " + id + " has an incomplete box");
                }
            }
            box = new Box(bounds[0], bounds[1], bounds[2], bounds[3], bounds[4], bounds[5]);
        }
        return new RegionRow(id, rs.getObject(2, UUID.class), cellX, cellZ,
                rs.getString(5), rs.getString(6), rs.getString(7), rs.getLong(8),
                rs.getObject(9, UUID.class), box, rs.getInt(16));
    }

    /** Inserts each row whose stored key is not in the table yet. A row already there is skipped. */
    private void insertHistory(List<HistoryRow> rows) throws SQLException {
        try (PreparedStatement exists = database.connection().prepareStatement(HISTORY_KEY_EXISTS);
             PreparedStatement insert = database.connection().prepareStatement(INSERT_HISTORY)) {
            for (HistoryRow row : rows) {
                exists.setString(1, row.idempotencyKey());
                try (ResultSet rs = exists.executeQuery()) {
                    if (rs.next()) {
                        continue;
                    }
                }
                insert.setObject(1, row.target());
                insert.setString(2, row.type());
                insert.setLong(3, row.happenedAt());
                insert.setString(4, row.detail());
                insert.setString(5, row.idempotencyKey());
                insert.executeUpdate();
            }
        }
    }

    @Override
    public synchronized List<HistoryRow> history(Collection<UUID> targets, int limit) throws StorageException {
        if (targets.isEmpty()) {
            return List.of();
        }
        String marks = String.join(", ", Collections.nCopies(targets.size(), "?"));
        String sql = "SELECT target, type, happened_at, detail, idempotency_key FROM history "
                + "WHERE target IN (" + marks + ") ORDER BY happened_at DESC, id DESC LIMIT ?";
        List<HistoryRow> rows = new ArrayList<>();
        List<Object> values = new ArrayList<>(targets);
        values.add(limit);
        try {
            database.query(sql, rs -> rows.add(new HistoryRow(rs.getObject(1, UUID.class), rs.getString(2),
                    rs.getLong(3), rs.getString(4), rs.getString(5))), values.toArray());
        } catch (SQLException e) {
            throw new StorageException("Could not read WorldCore history", e);
        }
        return rows;
    }

    @Override
    public synchronized int deleteHistoryBefore(String type, long before) throws StorageException {
        try {
            return database.update("DELETE FROM history WHERE type = ? AND happened_at < ?", type, before);
        } catch (SQLException e) {
            throw new StorageException("Could not delete old WorldCore history", e);
        }
    }

    @Override
    public synchronized int deleteHistory(String namespace) throws StorageException {
        // Compares the text before the colon exactly: LIKE would treat "_" as a wildcard.
        String sql = "DELETE FROM history WHERE LEFT(type, ?) = ? AND SUBSTRING(type, ?, 1) = ':'";
        try {
            return database.update(sql, namespace.length(), namespace, namespace.length() + 1);
        } catch (SQLException e) {
            throw new StorageException("Could not delete WorldCore history", e);
        }
    }

    @Override
    public synchronized void close() throws StorageException {
        database.close();
    }
}
