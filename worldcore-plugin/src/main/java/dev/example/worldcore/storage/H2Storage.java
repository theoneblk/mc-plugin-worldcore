package dev.example.worldcore.storage;

import dev.example.worldcore.api.Box;
import dev.example.worldcore.api.Database;
import dev.example.worldcore.api.StorageException;

import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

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
        try {
            this.database = Database.open(this.databasePath, Schema.TABLES);
        } catch (SQLException e) {
            throw new StorageException("Could not open the database: " + e.getMessage(), e);
        }
    }

    @Override
    public void backUpTo(Path file) throws StorageException {
        try {
            database.backUpTo(file);
        } catch (SQLException e) {
            throw new StorageException("Could not back up to " + file + ": " + e.getMessage(), e);
        }
    }

    @Override
    public Path backupFolder() {
        return databasePath.resolveSibling("backups");
    }

    @Override
    public synchronized Snapshot loadAll() throws StorageException {
        List<WorldRow> worlds = new ArrayList<>();
        List<RegionRow> regions = new ArrayList<>();
        List<PropertyRow> properties = new ArrayList<>();
        List<ConditionRow> conditions = new ArrayList<>();
        List<TagRow> tags = new ArrayList<>();
        try {
            try (PreparedStatement ps = database.connection().prepareStatement(
                    "SELECT id, name, seed, cell_size, active FROM world");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    worlds.add(new WorldRow(rs.getObject(1, UUID.class), rs.getString(2),
                            rs.getLong(3), rs.getInt(4), rs.getBoolean(5)));
                }
            }
            try (PreparedStatement ps = database.connection().prepareStatement(
                    "SELECT id, world, cell_x, cell_z, name, type, owner, created_at, merged_into, "
                            + "min_x, min_y, min_z, max_x, max_y, max_z, priority FROM region");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    regions.add(regionRow(rs));
                }
            }
            try (PreparedStatement ps = database.connection().prepareStatement(
                    "SELECT target, namespace, name, value_type, stored_value, written_at FROM property");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    PropertyId id = new PropertyId(rs.getObject(1, UUID.class),
                            rs.getString(2), rs.getString(3));
                    properties.add(new PropertyRow(id, rs.getString(4), rs.getString(5),
                            rs.getLong(6)));
                }
            }
            try (PreparedStatement ps = database.connection().prepareStatement(
                    "SELECT region, namespace, name, stored_value, since FROM region_condition");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ConditionId id = new ConditionId(rs.getObject(1, UUID.class),
                            rs.getString(2), rs.getString(3));
                    conditions.add(new ConditionRow(id, rs.getString(4), rs.getLong(5)));
                }
            }
            try (PreparedStatement ps = database.connection().prepareStatement("SELECT region, tag FROM region_tag");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    tags.add(new TagRow(rs.getObject(1, UUID.class), rs.getString(2)));
                }
            }
        } catch (SQLException e) {
            throw new StorageException("Could not read WorldCore data", e);
        }
        Set<String> historyNamespaces = new HashSet<>();
        try (PreparedStatement ps = database.connection().prepareStatement("SELECT DISTINCT type FROM history");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String type = rs.getString(1);
                int colon = type.indexOf(':');
                if (colon > 0) {
                    historyNamespaces.add(type.substring(0, colon));
                }
            }
        } catch (SQLException e) {
            throw new StorageException("Could not read WorldCore data", e);
        }
        List<IgnoredVillageRow> villages = new ArrayList<>();
        try (PreparedStatement ps = database.connection().prepareStatement("SELECT world, chunk_x, chunk_z FROM ignored_village");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                villages.add(new IgnoredVillageRow(rs.getObject(1, UUID.class), rs.getInt(2), rs.getInt(3)));
            }
        } catch (SQLException e) {
            throw new StorageException("Could not read WorldCore data", e);
        }
        List<PlayerRow> players = new ArrayList<>();
        try (PreparedStatement ps = database.connection().prepareStatement(
                "SELECT id, name, since FROM player ORDER BY since");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                players.add(new PlayerRow(rs.getObject(1, UUID.class), rs.getString(2), rs.getLong(3)));
            }
        } catch (SQLException e) {
            throw new StorageException("Could not read WorldCore data", e);
        }
        return new Snapshot(worlds, regions, properties, conditions, tags, historyNamespaces, villages, players);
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
        try (PreparedStatement ps = database.connection().prepareStatement(UPSERT_WORLD)) {
            for (WorldRow row : batch.worlds().values()) {
                ps.setObject(1, row.id());
                ps.setString(2, row.name());
                ps.setLong(3, row.seed());
                ps.setInt(4, row.cellSize());
                ps.setBoolean(5, row.active());
                ps.addBatch();
            }
            ps.executeBatch();
        }
        try (PreparedStatement ps = database.connection().prepareStatement(UPSERT_REGION);
             PreparedStatement delete = database.connection().prepareStatement(DELETE_REGION)) {
            for (Map.Entry<UUID, Optional<RegionRow>> entry : batch.regions().entrySet()) {
                if (entry.getValue().isEmpty()) {
                    delete.setObject(1, entry.getKey());
                    delete.addBatch();
                    continue;
                }
                RegionRow row = entry.getValue().get();
                ps.setObject(1, row.id());
                ps.setObject(2, row.world());
                ps.setObject(3, row.cellX(), Types.INTEGER);
                ps.setObject(4, row.cellZ(), Types.INTEGER);
                ps.setString(5, row.name());
                ps.setString(6, row.type());
                ps.setString(7, row.owner());
                ps.setLong(8, row.createdAt());
                ps.setObject(9, row.mergedInto(), Types.OTHER);
                Box box = row.box();
                ps.setObject(10, box == null ? null : box.minX(), Types.INTEGER);
                ps.setObject(11, box == null ? null : box.minY(), Types.INTEGER);
                ps.setObject(12, box == null ? null : box.minZ(), Types.INTEGER);
                ps.setObject(13, box == null ? null : box.maxX(), Types.INTEGER);
                ps.setObject(14, box == null ? null : box.maxY(), Types.INTEGER);
                ps.setObject(15, box == null ? null : box.maxZ(), Types.INTEGER);
                ps.setInt(16, row.priority());
                ps.addBatch();
            }
            ps.executeBatch();
            delete.executeBatch();
        }
        try (PreparedStatement upsert = database.connection().prepareStatement(UPSERT_PROPERTY);
             PreparedStatement delete = database.connection().prepareStatement(DELETE_PROPERTY)) {
            for (Map.Entry<PropertyId, Optional<PropertyRow>> entry : batch.properties().entrySet()) {
                PropertyId id = entry.getKey();
                Optional<PropertyRow> value = entry.getValue();
                if (value.isPresent()) {
                    PropertyRow row = value.get();
                    upsert.setObject(1, id.target());
                    upsert.setString(2, id.namespace());
                    upsert.setString(3, id.name());
                    upsert.setString(4, row.valueType());
                    upsert.setString(5, row.value());
                    upsert.setLong(6, row.writtenAt());
                    upsert.addBatch();
                } else {
                    delete.setObject(1, id.target());
                    delete.setString(2, id.namespace());
                    delete.setString(3, id.name());
                    delete.addBatch();
                }
            }
            upsert.executeBatch();
            delete.executeBatch();
        }
        try (PreparedStatement upsert = database.connection().prepareStatement(UPSERT_CONDITION);
             PreparedStatement delete = database.connection().prepareStatement(DELETE_CONDITION)) {
            for (Map.Entry<ConditionId, Optional<ConditionRow>> entry : batch.conditions().entrySet()) {
                ConditionId id = entry.getKey();
                Optional<ConditionRow> value = entry.getValue();
                if (value.isPresent()) {
                    ConditionRow row = value.get();
                    upsert.setObject(1, id.region());
                    upsert.setString(2, id.namespace());
                    upsert.setString(3, id.name());
                    upsert.setString(4, row.value());
                    upsert.setLong(5, row.since());
                    upsert.addBatch();
                } else {
                    delete.setObject(1, id.region());
                    delete.setString(2, id.namespace());
                    delete.setString(3, id.name());
                    delete.addBatch();
                }
            }
            upsert.executeBatch();
            delete.executeBatch();
        }
        try (PreparedStatement upsert = database.connection().prepareStatement(UPSERT_TAG);
             PreparedStatement delete = database.connection().prepareStatement(DELETE_TAG)) {
            for (Map.Entry<TagRow, Boolean> entry : batch.tags().entrySet()) {
                TagRow row = entry.getKey();
                PreparedStatement ps = entry.getValue() ? upsert : delete;
                ps.setObject(1, row.region());
                ps.setString(2, row.tag());
                ps.addBatch();
            }
            upsert.executeBatch();
            delete.executeBatch();
        }
        insertHistory(batch.history());
        insertVillages(batch.villages());
        upsertPlayers(batch.players());
    }

    private void upsertPlayers(List<PlayerRow> rows) throws SQLException {
        try (PreparedStatement ps = database.connection().prepareStatement(
                "MERGE INTO player (id, name, since) KEY (id) VALUES (?, ?, ?)")) {
            for (PlayerRow row : rows) {
                ps.setObject(1, row.id());
                ps.setString(2, row.name());
                ps.setLong(3, row.since());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    private void insertVillages(List<IgnoredVillageRow> rows) throws SQLException {
        if (rows.isEmpty()) {
            return;
        }
        try (PreparedStatement ps = database.connection().prepareStatement(
                "MERGE INTO ignored_village (world, chunk_x, chunk_z) KEY (world, chunk_x, chunk_z) VALUES (?, ?, ?)")) {
            for (IgnoredVillageRow row : rows) {
                ps.setObject(1, row.world(), Types.OTHER);
                ps.setInt(2, row.chunkX());
                ps.setInt(3, row.chunkZ());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    /** Inserts each row whose stored key is not in the table yet. A row already there is skipped. */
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
        try (PreparedStatement ps = database.connection().prepareStatement(sql)) {
            int index = 1;
            for (UUID target : targets) {
                ps.setObject(index++, target);
            }
            ps.setInt(index, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    rows.add(new HistoryRow(rs.getObject(1, UUID.class), rs.getString(2),
                            rs.getLong(3), rs.getString(4), rs.getString(5)));
                }
            }
        } catch (SQLException e) {
            throw new StorageException("Could not read WorldCore history", e);
        }
        return rows;
    }

    @Override
    public synchronized int deleteHistoryBefore(String type, long before) throws StorageException {
        try (PreparedStatement ps = database.connection().prepareStatement(
                "DELETE FROM history WHERE type = ? AND happened_at < ?")) {
            ps.setString(1, type);
            ps.setLong(2, before);
            return ps.executeUpdate();
        } catch (SQLException e) {
            throw new StorageException("Could not delete old WorldCore history", e);
        }
    }

    @Override
    public synchronized int deleteHistory(String namespace) throws StorageException {
        // Compares the text before the colon exactly: LIKE would treat "_" as a wildcard.
        String sql = "DELETE FROM history WHERE LEFT(type, ?) = ? AND SUBSTRING(type, ?, 1) = ':'";
        try (PreparedStatement ps = database.connection().prepareStatement(sql)) {
            ps.setInt(1, namespace.length());
            ps.setString(2, namespace);
            ps.setInt(3, namespace.length() + 1);
            return ps.executeUpdate();
        } catch (SQLException e) {
            throw new StorageException("Could not delete WorldCore history", e);
        }
    }

    @Override
    public synchronized void close() throws StorageException {
        try {
            database.close();
        } catch (SQLException e) {
            throw new StorageException("Could not close the WorldCore database", e);
        }
    }
}
