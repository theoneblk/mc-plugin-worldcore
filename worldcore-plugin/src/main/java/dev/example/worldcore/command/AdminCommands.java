package dev.example.worldcore.command;

import dev.example.worldcore.api.Commands;
import dev.example.worldcore.service.WorldCoreService;
import dev.example.worldcore.service.WorldCoreService.NamespaceStatus;
import dev.example.worldcore.service.WorldCoreService.NamespaceUsage;
import dev.example.worldcore.service.WorldCoreService.WorldStatus;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.CommandSender;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The administrator subcommands: {@code /worldcore status} and {@code /worldcore namespace}. Called on the
 * main thread. A purge finishes on the writer thread, and its result is handed back to the main thread.
 */
final class AdminCommands {

    /** How long a sender has to repeat a purge to confirm it. */
    static final long CONFIRM_MILLIS = 30_000L;

    private static final String USAGE_NAMESPACE = "Usage: /worldcore namespace list | purge <namespace>";

    /** A purge that was asked for and is waiting for the same sender to confirm it. */
    private record PendingPurge(String namespace, long expiresAt) {
    }

    private final WorldCoreService service;
    private final Executor mainThread;
    private final BooleanSupplier enabled;
    private final LongSupplier clock;
    private final Logger logger;
    private final Map<CommandSender, PendingPurge> pendingPurges = new HashMap<>();
    /** Whether a backup is running. Main thread only. */
    private boolean backingUp;

    /** The number of chunks waiting for structure discovery. */
    private final IntSupplier waitingChunks;

    /**
     * Creates the subcommands.
     *
     * @param service the service that holds the data
     * @param mainThread runs a task on the server main thread
     * @param enabled tells whether the plugin is still enabled
     * @param clock the current time in epoch milliseconds
     * @param logger receives the causes of failed purges
     */
    AdminCommands(WorldCoreService service, Executor mainThread, BooleanSupplier enabled, LongSupplier clock,
                  Logger logger, IntSupplier waitingChunks) {
        this.waitingChunks = Objects.requireNonNull(waitingChunks, "waitingChunks");
        this.service = Objects.requireNonNull(service, "service");
        this.mainThread = Objects.requireNonNull(mainThread, "mainThread");
        this.enabled = Objects.requireNonNull(enabled, "enabled");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    /**
     * Shows whether saving works, the number of unsaved changes, the active worlds and the namespaces.
     *
     * @param sender the sender
     */
    void status(CommandSender sender) {
        Commands.reply(sender, "WorldCore status", NamedTextColor.AQUA);
        Optional<String> error = service.saveError();
        if (error.isPresent()) {
            Commands.error(sender, "  Saving: failing: " + error.get());
        } else {
            Commands.success(sender, "  Saving: working");
        }
        Commands.info(sender, "  Unsaved changes: " + service.unsavedChanges());
        Commands.info(sender, "  Chunks waiting for structure discovery: " + waitingChunks.getAsInt());
        List<WorldStatus> worlds = service.activeWorlds();
        Commands.info(sender, "  Active worlds: " + worlds.size());
        for (WorldStatus world : worlds) {
            Commands.info(sender, "    " + world.name() + ": " + world.regions() + " region(s)");
        }
        Commands.info(sender, "  Namespaces:");
        for (NamespaceStatus namespace : service.namespaces()) {
            Commands.info(sender, "    " + namespace.name() + ": " + (namespace.active() ? "active" : "orphaned"));
        }
    }

    /**
     * Runs {@code namespace list} or {@code namespace purge <namespace>}.
     *
     * @param sender the sender
     * @param words the words after {@code namespace}
     */
    void namespace(CommandSender sender, String[] words) {
        if (words.length == 1 && words[0].equalsIgnoreCase("list")) {
            list(sender);
        } else if (words.length == 2 && words[0].equalsIgnoreCase("purge")) {
            purge(sender, words[1].toLowerCase(Locale.ROOT));
        } else {
            Commands.error(sender, USAGE_NAMESPACE);
        }
    }

    /**
     * Completes the words after {@code namespace}. Purge offers only orphaned namespaces.
     *
     * @param words the words after {@code namespace}, the last one being typed
     * @return the suggestions
     */
    List<String> complete(String[] words) {
        if (words.length == 1) {
            return Commands.complete(List.of("list", "purge"), words[0]);
        }
        if (words.length == 2 && words[0].equalsIgnoreCase("purge")) {
            return Commands.complete(orphaned(), words[1]);
        }
        return List.of();
    }

    private void list(CommandSender sender) {
        for (NamespaceStatus namespace : service.namespaces()) {
            Commands.info(sender, namespace.name() + ": " + (namespace.active() ? "active" : "orphaned"));
        }
    }

    private void purge(CommandSender sender, String namespace) {
        Optional<NamespaceStatus> status = find(namespace);
        if (status.isEmpty()) {
            pendingPurges.remove(sender);
            Commands.error(sender, "No namespace named " + namespace + " is known.");
            return;
        }
        if (WorldCoreService.RESERVED_NAMESPACE.equals(namespace)) {
            pendingPurges.remove(sender);
            Commands.error(sender, "The namespace worldcore is WorldCore's own and cannot be purged.");
            return;
        }
        if (status.get().active()) {
            pendingPurges.remove(sender);
            Commands.error(sender, "The namespace " + namespace
                    + " is held by an enabled plugin and cannot be purged.");
            return;
        }
        long now = clock.getAsLong();
        PendingPurge pending = pendingPurges.remove(sender);
        if (pending != null && pending.namespace().equals(namespace) && now <= pending.expiresAt()) {
            run(sender, namespace);
            return;
        }
        if (pending != null && pending.namespace().equals(namespace)) {
            Commands.info(sender, "The earlier confirmation for " + namespace + " expired.");
        }
        NamespaceUsage usage = service.namespaceUsage(namespace);
        pendingPurges.put(sender, new PendingPurge(namespace, now + CONFIRM_MILLIS));
        Commands.warn(sender, "Purging " + namespace + " would delete " + usage.properties()
                + " propert" + (usage.properties() == 1 ? "y" : "ies") + ", " + usage.conditions()
                + " condition(s), " + usage.overlays() + " overlay(s) and its history.");
        Commands.warn(sender, "Run /worldcore namespace purge " + namespace
                + " again within 30 seconds to confirm.");
    }

    /** Purges a namespace that the sender has confirmed. The service checks it is still orphaned. */
    private void run(CommandSender sender, String namespace) {
        NamespaceUsage usage = service.namespaceUsage(namespace);
        CompletableFuture<Integer> saved;
        try {
            saved = service.purgeNamespace(namespace);
        } catch (IllegalStateException e) {
            Commands.error(sender, e.getMessage());
            return;
        }
        saved.whenComplete((deleted, failure) -> mainThread.execute(() -> {
            if (!enabled.getAsBoolean()) {
                return;
            }
            if (failure != null) {
                Throwable cause = unwrap(failure);
                logger.log(Level.WARNING, "Could not purge namespace " + namespace, cause);
                Commands.error(sender, "Purge of " + namespace + " failed: " + cause.getMessage()
                        + " Run /worldcore status to see the saving error.");
                return;
            }
            Commands.success(sender, "Purged " + namespace + ": " + usage.properties() + " propert"
                    + (usage.properties() == 1 ? "y" : "ies") + ", " + usage.conditions() + " condition(s), "
                    + usage.overlays() + " overlay(s) and " + deleted + " history row(s), saved.");
        }));
    }

    private Optional<NamespaceStatus> find(String namespace) {
        return service.namespaces().stream().filter(listed -> listed.name().equals(namespace)).findFirst();
    }

    private List<String> orphaned() {
        List<String> names = new ArrayList<>();
        for (NamespaceStatus namespace : service.namespaces()) {
            if (!namespace.active() && !WorldCoreService.RESERVED_NAMESPACE.equals(namespace.name())) {
                names.add(namespace.name());
            }
        }
        return names;
    }

    /**
     * Copies the database to the backups folder, in the background. Refuses while another backup is running.
     *
     * @param sender the sender, who is told the file or the failure
     */
    void backup(CommandSender sender) {
        if (backingUp) {
            Commands.error(sender, "A backup is already running. Wait for it to finish.");
            return;
        }
        backingUp = true;
        service.backup().whenComplete((path, failure) -> mainThread.execute(() -> {
            backingUp = false;
            if (failure == null) {
                Commands.success(sender, "Backup written to " + path + ".");
            } else {
                Commands.error(sender, "The backup failed: " + (failure.getCause() != null
                        ? failure.getCause().getMessage() : failure.getMessage()));
            }
        }));
    }

    private static Throwable unwrap(Throwable failure) {
        return failure instanceof CompletionException && failure.getCause() != null ? failure.getCause() : failure;
    }
}
