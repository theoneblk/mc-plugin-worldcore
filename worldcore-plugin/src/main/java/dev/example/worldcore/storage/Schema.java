package dev.example.worldcore.storage;

import java.util.List;

/** The tables of the WorldCore database. */
final class Schema {

    /** The tables of 1.0. Never change these, not even their spacing: existing databases would be refused. */
    static final List<String> TABLES = List.of(
            "CREATE TABLE IF NOT EXISTS world (id UUID PRIMARY KEY, name VARCHAR(255) NOT NULL, seed BIGINT NOT NULL, "
                    + "cell_size INT NOT NULL, active BOOLEAN NOT NULL)",
            "CREATE TABLE IF NOT EXISTS region (id UUID PRIMARY KEY, world UUID NOT NULL, cell_x INT, cell_z INT, "
                    + "name VARCHAR(255) NOT NULL, type VARCHAR(129) NOT NULL, owner VARCHAR(64) NOT NULL, "
                    + "created_at BIGINT NOT NULL, merged_into UUID, "
                    + "min_x INT, min_y INT, min_z INT, max_x INT, max_y INT, max_z INT, "
                    + "priority INT DEFAULT 0 NOT NULL, UNIQUE (world, cell_x, cell_z))",
            "CREATE TABLE IF NOT EXISTS property (target UUID NOT NULL, namespace VARCHAR(64) NOT NULL, "
                    + "name VARCHAR(64) NOT NULL, value_type VARCHAR(16) NOT NULL, "
                    + "stored_value VARCHAR(4096) NOT NULL, written_at BIGINT NOT NULL, "
                    + "PRIMARY KEY (target, namespace, name))",
            "CREATE TABLE IF NOT EXISTS region_condition (region UUID NOT NULL, namespace VARCHAR(64) NOT NULL, "
                    + "name VARCHAR(64) NOT NULL, stored_value VARCHAR(1024) NOT NULL, since BIGINT NOT NULL, "
                    + "PRIMARY KEY (region, namespace, name))",
            "CREATE TABLE IF NOT EXISTS region_tag (region UUID NOT NULL, tag VARCHAR(129) NOT NULL, "
                    + "PRIMARY KEY (region, tag))",
            "CREATE TABLE IF NOT EXISTS history (id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY, "
                    + "target UUID NOT NULL, type VARCHAR(129) NOT NULL, happened_at BIGINT NOT NULL, "
                    + "detail VARCHAR(1024) NOT NULL, idempotency_key VARCHAR(255) NOT NULL UNIQUE)",
            "CREATE INDEX IF NOT EXISTS history_target ON history (target, happened_at)",
            // since is when the player got the name, so that the latest holder of a name wins
            "CREATE TABLE IF NOT EXISTS player (id UUID PRIMARY KEY, name VARCHAR(64) NOT NULL, since BIGINT NOT NULL)",
            // villages that discovery must not settle again
            "CREATE TABLE IF NOT EXISTS ignored_village (world UUID NOT NULL, chunk_x INT NOT NULL, "
                    + "chunk_z INT NOT NULL, PRIMARY KEY (world, chunk_x, chunk_z))");

    private static final String ADMIN_SETTLEMENTS =
            "SELECT id FROM region WHERE type = 'worldcore:settlement' AND owner = 'worldcore:admin'";

    /** The changes since 1.0, oldest first, each a list of statements. Add new ones at the end; never change one. */
    static final List<List<String>> UPGRADES = List.of(
            // 1.2: settlements come from structures and plugins only, so those drawn by administrators go. As
            // with every removed overlay, the history is kept.
            List.of("DELETE FROM property WHERE target IN (" + ADMIN_SETTLEMENTS + ")",
                    "DELETE FROM region_condition WHERE region IN (" + ADMIN_SETTLEMENTS + ")",
                    "DELETE FROM region_tag WHERE region IN (" + ADMIN_SETTLEMENTS + ")",
                    "DELETE FROM region WHERE type = 'worldcore:settlement' AND owner = 'worldcore:admin'"),
            List.of("CREATE TABLE placed_block (world UUID NOT NULL, x INT NOT NULL, y INT NOT NULL, z INT NOT NULL, "
                    + "PRIMARY KEY (world, x, y, z))"));

    private Schema() {
    }
}
