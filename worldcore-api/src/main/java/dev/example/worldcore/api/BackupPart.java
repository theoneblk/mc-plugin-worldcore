package dev.example.worldcore.api;

import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

/** What a plugin adds to the backup of the whole server. See {@link WorldCore#includeInBackup}. */
@FunctionalInterface
public interface BackupPart {

    /**
     * Saves the plugin's unsaved changes, then copies its database with {@link Database#backUpTo}. Called on
     * the main thread, so the work must be done on another one.
     *
     * @param file the zip file to write; its folder exists
     * @return a future that completes when the file is written, or fails if either step failed
     */
    CompletableFuture<?> backUp(Path file);
}
