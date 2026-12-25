package dev.example.worldcore.api;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Properties;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.plugin.Plugin;

/**
 * An H2 database file that belongs to one plugin. WorldCore brings the H2 library, so plugins don't.
 *
 * <p>There is one connection, which is replaced after work that failed. Changes are on disk
 * when a call returns. Use it from one thread at a time, which should not be the main thread while the
 * server runs.
 *
 * <p>The file remembers the statements that made it. Opening it runs the upgrades it has not had, all or none,
 * and keeps a copy of the old file beside it, named {@code <file>-before-upgrade-<time>.mv.db}. A file made by
 * a newer version, or from other statements, is refused and left alone.
 */
public final class Database implements AutoCloseable {

    private static final Logger LOGGER = Logger.getLogger(Database.class.getName());

    /** Work that is stored completely or not at all. */
    @FunctionalInterface
    public interface Work {
        void run(Connection connection) throws SQLException;
    }

    /** Reads the current row of a result. */
    @FunctionalInterface
    public interface Row {
        void read(ResultSet row) throws SQLException, StorageException;
    }

    /** What a file has had. {@code isNew} means this start created it. */
    private record Found(int upgrades, boolean isNew) {
    }

    private static final String UPGRADING = "-upgrading";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS");

    private final Path file;
    private final List<String> tables;
    private final List<List<String>> upgrades;
    private Connection connection;
    private boolean closed;

    private Database(Path file, List<String> tables, List<List<String>> upgrades) {
        this.file = file.toAbsolutePath();
        this.tables = List.copyOf(tables);
        this.upgrades = upgrades.stream().map(List::copyOf).toList();
    }

    /**
     * Where a plugin keeps its database, for {@link #open}: {@code plugins/MyPlugin/data/myplugin}. Restoring a
     * WorldCore backup relies on this place. {@link #open} creates the folder.
     */
    public static Path fileFor(Plugin plugin) {
        return plugin.getDataFolder().toPath().resolve("data").resolve(plugin.getName().toLowerCase(Locale.ROOT));
    }

    /**
     * Opens a database file that has had no upgrades. The same as {@link #open(Path, List, List)} with an
     * empty list of upgrades.
     *
     * @param file the path without extension; H2 appends {@code .mv.db}
     * @param tables the statements that create the tables
     * @return the open database
     * @throws StorageException if it cannot be opened, or was made with other statements
     */
    public static Database open(Path file, List<String> tables) throws StorageException {
        return open(file, tables, List.of());
    }

    /**
     * Opens a database file, creates it with its folder and tables if it is new, and upgrades it if it is old.
     *
     * <p>Never change a statement that was released, not even its spacing: files made with it would be refused.
     * To change the tables, add an upgrade at the end of the list. A new file gets the tables and then every
     * upgrade.
     *
     * @param file the path without extension; H2 appends {@code .mv.db}
     * @param tables the statements that create the tables of the first release. They can run more than once, so
     *     each must be a {@code CREATE ... IF NOT EXISTS}
     * @param upgrades the statements of each upgrade, oldest first, such as {@code ALTER TABLE ... ADD COLUMN}
     * @return the open database
     * @throws StorageException if it cannot be opened, an upgrade failed, or it was made by a newer version or with
     *     other statements. The file is then as it was
     */
    public static Database open(Path file, List<String> tables, List<List<String>> upgrades) throws StorageException {
        Database database = new Database(Objects.requireNonNull(file, "file"),
                Objects.requireNonNull(tables, "tables"), Objects.requireNonNull(upgrades, "upgrades"));
        try {
            database.connection();
        } catch (SQLException e) {
            throw new StorageException("Could not open the database: " + e.getMessage(), e);
        }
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
     * Reads every row that a query finds.
     *
     * @param values what to fill in for the question marks, in order
     */
    public synchronized void query(String sql, Row row, Object... values) throws SQLException, StorageException {
        try (PreparedStatement statement = connection().prepareStatement(sql)) {
            bind(statement, values);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    row.read(result);
                }
            }
        }
    }

    /**
     * Runs one statement that changes data.
     *
     * @param values what to fill in for the question marks, in order
     * @return how many rows it changed
     */
    public synchronized int update(String sql, Object... values) throws SQLException {
        try (PreparedStatement statement = connection().prepareStatement(sql)) {
            bind(statement, values);
            return statement.executeUpdate();
        }
    }

    /**
     * Runs one statement for each item, together. Call it in {@link #inTransaction}, or a failure can leave some
     * of them stored.
     *
     * @param values gives what to fill in for the question marks, in order
     */
    public synchronized <T> void batch(String sql, Collection<T> items, Function<? super T, Object[]> values)
            throws SQLException {
        if (items.isEmpty()) {
            return;
        }
        try (PreparedStatement statement = connection().prepareStatement(sql)) {
            for (T item : items) {
                bind(statement, values.apply(item));
                statement.addBatch();
            }
            statement.executeBatch();
        }
    }

    private static void bind(PreparedStatement statement, Object[] values) throws SQLException {
        for (int i = 0; i < values.length; i++) {
            statement.setObject(i + 1, values[i]);
        }
    }

    /**
     * Writes a copy of the whole database, which can be opened after unzipping it.
     *
     * @param file the zip file to write
     */
    public synchronized void backUpTo(Path file) throws StorageException {
        try (PreparedStatement backup = connection().prepareStatement("BACKUP TO ?")) {
            backup.setString(1, file.toString());
            backup.executeUpdate();
        } catch (SQLException e) {
            throw new StorageException("Could not back up to " + file + ": " + e.getMessage(), e);
        }
    }

    /** Closes the database for good. Closing again does nothing. A failure is only logged. */
    @Override
    public synchronized void close() {
        closed = true;
        if (connection != null) {
            try {
                connection.close();
            } catch (SQLException e) {
                LOGGER.log(Level.WARNING, "Could not close the database " + file, e);
            }
        }
    }

    private Connection connect() throws SQLException {
        try {
            Files.createDirectories(file.getParent());
        } catch (IOException e) {
            throw new SQLException("Could not create the folder " + file.getParent(), e);
        }
        Connection opened = openFile(file);
        try {
            Found found = createTables(opened);
            if (found.upgrades() == upgrades.size()) {
                return opened;
            }
            opened.close(); // an open file cannot be copied or replaced
            upgrade(found);
        } catch (SQLException | RuntimeException | Error e) {
            closeQuietly(opened); // releases the file
            throw e;
        }
        return openFile(file);
    }

    private static Connection openFile(Path path) throws SQLException {
        // Not through DriverManager, which does not find drivers in libraries that Paper loaded. Without
        // WRITE_DELAY=0, a crash loses the last half second.
        String url = "jdbc:h2:file:" + path.toString().replace('\\', '/') + ";DB_CLOSE_ON_EXIT=FALSE;WRITE_DELAY=0";
        return new org.h2.Driver().connect(url, new Properties());
    }

    /**
     * Creates the tables of a new file, and finds out how many upgrades an existing one has had. The statements
     * are stored before they run, so that an interrupted first start can continue.
     */
    private Found createTables(Connection opened) throws SQLException {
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
            boolean isNew = stored == null && empty;
            if (isNew) {
                stored = layout(0);
                try (PreparedStatement insert = opened.prepareStatement("INSERT INTO database_layout VALUES (?)")) {
                    insert.setString(1, stored);
                    insert.executeUpdate();
                }
            }
            int done = upgrades.size();
            while (done >= 0 && !layout(done).equals(stored)) {
                done--;
            }
            if (done < 0) {
                throw otherLayout();
            }
            if (done == 0) { // later, an upgrade may have dropped or renamed one of these tables
                for (String table : tables) {
                    statement.execute(table);
                }
            }
            return new Found(done, isNew);
        }
    }

    /** The statements that made a file which has had this many upgrades. */
    private String layout(int done) {
        List<String> statements = new ArrayList<>(tables);
        upgrades.subList(0, done).forEach(statements::addAll);
        return String.join(";\n", statements);
    }

    /**
     * Upgrades a copy, and puts it in place of the file when every step has worked. H2 cannot roll back a
     * change of a table, so this is what keeps the file whole if a step fails or the server stops halfway.
     */
    private void upgrade(Found found) throws SQLException {
        Path data = withSuffix(".mv.db");
        Path copy = withSuffix(UPGRADING);
        Path copyData = withSuffix(UPGRADING + ".mv.db");
        try {
            Files.copy(data, copyData, StandardCopyOption.REPLACE_EXISTING);
            try (Connection opened = openFile(copy); Statement statement = opened.createStatement();
                 PreparedStatement update = opened.prepareStatement("UPDATE database_layout SET statements = ?")) {
                for (List<String> step : upgrades.subList(found.upgrades(), upgrades.size())) {
                    for (String sql : step) {
                        statement.execute(sql);
                    }
                }
                update.setString(1, layout(upgrades.size()));
                update.executeUpdate();
            }
            force(copyData);
            if (!found.isNew()) {
                keepOld(data);
            }
            Files.move(copyData, data, StandardCopyOption.ATOMIC_MOVE);
        } catch (SQLException | IOException e) {
            throw new SQLException("Could not upgrade " + data + ", which was left as it was: " + e.getMessage(), e);
        } finally {
            deleteQuietly(copyData);
            deleteQuietly(withSuffix(UPGRADING + ".trace.db")); // H2 writes failed statements here
        }
    }

    /** Copies the file beside itself. The copy gets its name when it is complete. */
    private void keepOld(Path data) throws IOException {
        Path partial = withSuffix(".partial");
        try {
            Files.copy(data, partial, StandardCopyOption.REPLACE_EXISTING);
            force(partial);
            Files.move(partial, withSuffix("-before-upgrade-" + LocalDateTime.now().format(TIME) + ".mv.db"),
                    StandardCopyOption.ATOMIC_MOVE);
        } finally {
            deleteQuietly(partial);
        }
    }

    private Path withSuffix(String suffix) {
        return file.resolveSibling(file.getFileName() + suffix);
    }

    /** Waits until the file is on disk, so that a power cut cannot lose it after the old one is replaced. */
    private static void force(Path path) throws IOException {
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.WRITE)) {
            channel.force(true);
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
                + "Use that version or a newer one, or move the file away to start without data.");
    }

    private static void closeQuietly(Connection broken) {
        try {
            broken.close();
        } catch (SQLException ignored) {
            // The failure that led here is the one worth reporting.
        }
    }

    private static void deleteQuietly(Path leftover) {
        try {
            Files.deleteIfExists(leftover);
        } catch (IOException ignored) {
            // The next upgrade replaces it.
        }
    }
}
