package dev.example.worldcore.api;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Objects;
import java.util.Properties;

/**
 * An H2 database file that belongs to one plugin. WorldCore brings the H2 library, so plugins don't.
 *
 * <p>There is one connection, which is replaced after work that failed. Changes are on disk
 * when a call returns. Use it from one thread at a time, which should not be the main thread while the
 * server runs.
 *
 * <p>There are no upgrades: a file whose tables were made from other statements is refused and left alone.
 */
public final class Database implements AutoCloseable {

    /** Work that is stored completely or not at all. */
    @FunctionalInterface
    public interface Work {
        void run(Connection connection) throws SQLException;
    }

    private final Path file;
    private final List<String> tables;
    private Connection connection;
    private boolean closed;

    private Database(Path file, List<String> tables) {
        this.file = file.toAbsolutePath();
        this.tables = List.copyOf(tables);
    }

    /**
     * Opens a database file, and creates it with its folder and tables if it is new.
     *
     * @param file the path without extension; H2 appends {@code .mv.db}
     * @param tables the statements that create the tables. They run at every start, so each must be a
     *     {@code CREATE ... IF NOT EXISTS}
     * @return the open database
     * @throws SQLException if it cannot be opened, or was made with other statements
     */
    public static Database open(Path file, List<String> tables) throws SQLException {
        Database database = new Database(Objects.requireNonNull(file, "file"), Objects.requireNonNull(tables, "tables"));
        database.connection();
        return database;
    }

    /**
     * The connection, in auto-commit mode. Ask for it each time, because it can be replaced after a failure.
     *
     * @throws SQLException if this database is closed or cannot be opened again
     */
    public synchronized Connection connection() throws SQLException {
        if (closed) {
            throw new SQLException("The database " + file + " is closed");
        }
        if (connection == null || connection.isClosed()) {
            connection = connect();
        }
        return connection;
    }

    /**
     * Runs work in one transaction, and rolls it back if it throws anything.
     *
     * @throws SQLException if the work or storing it failed; nothing was stored
     */
    public synchronized void inTransaction(Work work) throws SQLException {
        Connection current = connection();
        boolean stored = false;
        try {
            current.setAutoCommit(false);
            work.run(current);
            current.commit();
            current.setAutoCommit(true);
            stored = true;
        } finally {
            if (!stored) {
                // Closing rolls back. H2 can stay broken after a disk error, so the next call opens the file anew.
                closeQuietly(current);
            }
        }
    }

    /**
     * Writes a copy of the whole database, which can be opened after unzipping it.
     *
     * @param file the zip file to write
     */
    public synchronized void backUpTo(Path file) throws SQLException {
        try (PreparedStatement backup = connection().prepareStatement("BACKUP TO ?")) {
            backup.setString(1, file.toString());
            backup.executeUpdate();
        }
    }

    /** Closes the database for good. Closing again does nothing. */
    @Override
    public synchronized void close() throws SQLException {
        closed = true;
        if (connection != null) {
            connection.close();
        }
    }

    private Connection connect() throws SQLException {
        try {
            Files.createDirectories(file.getParent());
        } catch (IOException e) {
            throw new SQLException("Could not create the folder " + file.getParent(), e);
        }
        // Not through DriverManager, which does not find drivers in libraries that Paper loaded. Without
        // WRITE_DELAY=0, a crash loses the last half second.
        String url = "jdbc:h2:file:" + file.toString().replace('\\', '/') + ";DB_CLOSE_ON_EXIT=FALSE;WRITE_DELAY=0";
        Connection opened = new org.h2.Driver().connect(url, new Properties());
        try {
            createTables(opened);
            return opened;
        } catch (SQLException | RuntimeException | Error e) {
            closeQuietly(opened); // releases the file
            throw e;
        }
    }

    /** The statements are stored before they run, so that an interrupted first start can continue. */
    private void createTables(Connection opened) throws SQLException {
        String expected = String.join(";\n", tables);
        try (Statement statement = opened.createStatement()) {
            boolean empty = count(statement, "INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = 'PUBLIC' "
                    + "AND TABLE_NAME <> 'DATABASE_LAYOUT'") == 0;
            if (!empty && count(statement, "INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME = 'DATABASE_LAYOUT'") == 0) {
                throw otherLayout();
            }
            statement.execute("CREATE TABLE IF NOT EXISTS database_layout (statements VARCHAR(1000000) NOT NULL)");
            String stored = null;
            try (ResultSet rows = statement.executeQuery("SELECT statements FROM database_layout")) {
                if (rows.next()) {
                    stored = rows.getString(1);
                }
            }
            if (stored == null && empty) {
                try (PreparedStatement insert = opened.prepareStatement("INSERT INTO database_layout VALUES (?)")) {
                    insert.setString(1, expected);
                    insert.executeUpdate();
                }
            } else if (!expected.equals(stored)) {
                throw otherLayout();
            }
            for (String table : tables) {
                statement.execute(table);
            }
        }
    }

    private static int count(Statement statement, String from) throws SQLException {
        try (ResultSet rows = statement.executeQuery("SELECT COUNT(*) FROM " + from)) {
            rows.next();
            return rows.getInt(1);
        }
    }

    private SQLException otherLayout() {
        return new SQLException(file + ".mv.db was made by another version of this plugin, with other tables. "
                + "Use that version, or move the file away to start without data.");
    }

    private static void closeQuietly(Connection broken) {
        try {
            broken.close();
        } catch (SQLException ignored) {
            // The failure that led here is the one worth reporting.
        }
    }
}
