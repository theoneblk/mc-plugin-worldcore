package dev.example.worldcore.service;

import dev.example.worldcore.api.BackupPart;
import dev.example.worldcore.api.StorageException;
import dev.example.worldcore.storage.WriteBehind;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;
import org.bukkit.plugin.Plugin;

/**
 * Copies the databases of WorldCore and of the plugins that asked for it to one folder. They refer to each
 * other's regions and settlements, so only copies from the same moment fit together. Main thread only.
 */
final class Backups {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS");
    /** A plugin that is disabled halfway may never finish its part. */
    private static final long LIMIT_MINUTES = 5;

    private record Included(Plugin plugin, BackupPart part) {
    }

    private final WriteBehind writer;
    private final Map<String, Included> parts = new TreeMap<>();

    Backups(WriteBehind writer) {
        this.writer = writer;
    }

    void include(Plugin plugin, BackupPart part) {
        parts.put(plugin.getName(), new Included(plugin, Objects.requireNonNull(part, "part")));
    }

    CompletableFuture<Path> start() {
        Path folder = writer.backupFolder().resolve(LocalDateTime.now().format(TIME));
        // Under another name until it is complete, so that a folder named as a backup always is.
        Path partial = folder.resolveSibling(folder.getFileName() + ".partial");
        try {
            Files.createDirectories(partial.getParent());
            Files.createDirectory(partial);
        } catch (IOException e) {
            return CompletableFuture.failedFuture(new StorageException("Could not create the folder " + partial, e));
        }
        parts.values().removeIf(included -> !included.plugin().isEnabled());
        List<CompletableFuture<String>> problems = new ArrayList<>();
        problems.add(problem("WorldCore", writer::backUpTo, partial));
        parts.forEach((name, included) -> problems.add(problem(name, included.part(), partial)));
        return CompletableFuture.allOf(problems.toArray(CompletableFuture[]::new)).thenApply(ignored -> {
            List<String> failed = problems.stream().map(CompletableFuture::join).filter(Objects::nonNull).toList();
            try {
                if (failed.isEmpty()) {
                    return Files.move(partial, folder);
                }
                delete(partial);
            } catch (IOException e) {
                throw new CompletionException(new StorageException("Could not finish the backup in " + partial, e));
            }
            throw new CompletionException(new StorageException(String.join("; ", failed)));
        });
    }

    /** Runs one part. The result is null if it worked, and otherwise says what went wrong. */
    private static CompletableFuture<String> problem(String name, BackupPart part, Path folder) {
        CompletableFuture<?> done;
        try {
            done = part.backUp(folder.resolve(name + ".zip"));
        } catch (RuntimeException e) {
            done = CompletableFuture.failedFuture(e);
        }
        return done.thenApply(ignored -> (String) null).orTimeout(LIMIT_MINUTES, TimeUnit.MINUTES)
                .exceptionally(failure -> {
                    Throwable cause = failure instanceof CompletionException && failure.getCause() != null
                            ? failure.getCause() : failure;
                    return name + ": " + (cause instanceof TimeoutException ? "took too long" : cause.getMessage());
                });
    }

    private static void delete(Path folder) throws IOException {
        List<Path> files;
        try (Stream<Path> found = Files.list(folder)) {
            files = found.toList();
        }
        for (Path file : files) {
            Files.delete(file);
        }
        Files.delete(folder);
    }
}
