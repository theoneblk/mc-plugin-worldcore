package dev.example.worldcore.storage;

import dev.example.worldcore.api.StorageException;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Durable storage for WorldCore worlds, regions, properties, conditions, tags and history. */
public interface Storage extends AutoCloseable {

    /**
     * Reads everything stored.
     *
     * @return the stored rows
     * @throws StorageException if the data cannot be read
     */
    Snapshot loadAll() throws StorageException;

    /**
     * Saves a batch atomically: either every change in it is saved, or none is.
     *
     * @param batch the changes to save
     * @throws StorageException if the batch could not be saved
     */
    void write(Batch batch) throws StorageException;

    /**
     * Reads the history rows of some targets, newest first.
     *
     * @param targets the world or region ids to read
     * @param limit the most rows to return
     * @return the rows, ordered by time descending, then by recording order descending
     * @throws StorageException if the rows cannot be read
     */
    List<HistoryRow> history(Collection<UUID> targets, int limit) throws StorageException;

    /**
     * Deletes every history row whose type belongs to a namespace, in one transaction. Only the text
     * before the colon of the type is compared, exactly; other namespaces are not touched.
     *
     * @param namespace the namespace, such as {@code alpha}
     * @return the number of rows deleted
     * @throws StorageException if the rows could not be deleted
     */
    int deleteHistory(String namespace) throws StorageException;

    /**
     * Deletes the history rows of one type that happened before a time.
     *
     * @param type the exact type, such as {@code ecosystem:resource_depleted}
     * @param before the time in epoch milliseconds; a row at exactly this time is kept
     * @return the number of rows deleted
     * @throws StorageException if the rows could not be deleted
     */
    int deleteHistoryBefore(String type, long before) throws StorageException;

    /**
     * Writes a complete copy of the stored data to a new zip file.
     *
     * @throws StorageException if the copy could not be written
     */
    void backUpTo(Path file) throws StorageException;

    /** The folder that backups go to. It need not exist. */
    Path backupFolder();

    /**
     * Closes the storage.
     *
     * @throws StorageException if the storage could not be closed cleanly
     */
    void close() throws StorageException;
}
