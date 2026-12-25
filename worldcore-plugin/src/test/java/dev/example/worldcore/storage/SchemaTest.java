package dev.example.worldcore.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.example.worldcore.api.Database;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SchemaTest {

    @TempDir
    Path dir;

    @Test
    void theReleasedTablesAreNeverChanged() {
        assertEquals(969742200, String.join(";\n", Schema.TABLES).hashCode(),
                "Existing databases would be refused. Undo the change and add it to Schema.UPGRADES instead.");
    }

    @Test
    void theUpgradeDeletesOnlySettlementsDrawnByAdministrators() throws Exception {
        Path file = dir.resolve("worldcore");
        try (Database old = Database.open(file, Schema.TABLES); Statement statement = old.connection().createStatement()) {
            overlay(statement, 1, "drawn", "worldcore:settlement", "worldcore:admin");
            overlay(statement, 2, "village", "worldcore:settlement", "worldcore");
            overlay(statement, 3, "town", "worldcore:settlement", "alpha");
            overlay(statement, 4, "zone", "alpha:zone", "worldcore:admin");
        }
        try (Database upgraded = Database.open(file, Schema.TABLES, Schema.UPGRADES);
             Statement statement = upgraded.connection().createStatement()) {
            assertEquals(List.of("town", "village", "zone"), names(statement, "SELECT name FROM region"));
            assertEquals(List.of("town", "village", "zone"), names(statement, "SELECT stored_value FROM property"));
            assertEquals(List.of("town", "village", "zone"),
                    names(statement, "SELECT stored_value FROM region_condition"));
            assertEquals(List.of("a:town", "a:village", "a:zone"), names(statement, "SELECT tag FROM region_tag"));
            assertEquals(List.of("drawn", "town", "village", "zone"), names(statement, "SELECT detail FROM history"));
        }
    }

    private static void overlay(Statement statement, int number, String name, String type, String owner)
            throws Exception {
        String id = "'00000000-0000-0000-0000-00000000000" + number + "'";
        statement.execute("INSERT INTO region (id, world, name, type, owner, created_at) VALUES (" + id + ", " + id
                + ", '" + name + "', '" + type + "', '" + owner + "', 1)");
        statement.execute("INSERT INTO property VALUES (" + id + ", 'a', 'b', 'STRING', '" + name + "', 1)");
        statement.execute("INSERT INTO region_condition VALUES (" + id + ", 'a', 'b', '" + name + "', 1)");
        statement.execute("INSERT INTO region_tag VALUES (" + id + ", 'a:" + name + "')");
        statement.execute("INSERT INTO history (target, type, happened_at, detail, idempotency_key) VALUES (" + id
                + ", 'a:b', 1, '" + name + "', '" + name + "')");
    }

    private static List<String> names(Statement statement, String query) throws Exception {
        TreeSet<String> found = new TreeSet<>();
        try (ResultSet rows = statement.executeQuery(query)) {
            while (rows.next()) {
                found.add(rows.getString(1));
            }
        }
        return List.copyOf(found);
    }
}
