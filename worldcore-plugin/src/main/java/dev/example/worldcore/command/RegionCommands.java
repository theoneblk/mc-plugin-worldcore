package dev.example.worldcore.command;

import dev.example.worldcore.api.Commands;
import dev.example.worldcore.api.Key;
import dev.example.worldcore.api.Region;
import dev.example.worldcore.service.WorldCoreService;
import org.bukkit.World;
import org.bukkit.command.CommandSender;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * The administrator region edits: rename, retype, tag and merge. Each one needs the worldcore.admin permission
 * and replies only after its change is saved.
 */
final class RegionCommands {

    private static final String USAGE = "Usage: /wc region rename <region> <new name> | retype <region> <namespace:name>"
            + " | tag <region> <add|remove> <namespace:name> | merge <survivor> <merged>."
            + " A region name with spaces goes in quotes, such as \"Old Camp\".";

    private final WorldCoreService service;
    private final Executor mainThread;
    private final RegionFinder finder;
    private final Confirmations confirmations;
    private final Predicate<CommandSender> admin;

    /**
     * Creates the region edits.
     *
     * @param service the service that holds the regions
     * @param mainThread runs replies on the main thread
     * @param loadedWorlds the worlds the server has loaded
     * @param clock the current time in epoch milliseconds
     * @param admin tells whether the sender has the admin permission
     */
    RegionCommands(WorldCoreService service, Executor mainThread, Supplier<Collection<World>> loadedWorlds,
                   LongSupplier clock, Predicate<CommandSender> admin) {
        this.service = Objects.requireNonNull(service, "service");
        this.mainThread = Objects.requireNonNull(mainThread, "mainThread");
        this.finder = new RegionFinder(service, loadedWorlds);
        this.confirmations = new Confirmations(clock);
        this.admin = Objects.requireNonNull(admin, "admin");
    }

    /**
     * Runs one edit. The arguments are the words after {@code region rename}, {@code region retype}, and so on.
     *
     * @param sender the sender
     * @param subcommand rename, retype, tag or merge
     * @param words the words after the subcommand
     */
    void handle(CommandSender sender, String subcommand, String[] words) {
        if (!admin.test(sender)) {
            return;
        }
        String text = String.join(" ", words).trim();
        List<Arguments.Token> tokens;
        try {
            tokens = Arguments.split(text);
        } catch (IllegalArgumentException e) {
            Commands.error(sender, e.getMessage());
            return;
        }
        switch (subcommand.toLowerCase(Locale.ROOT)) {
            case "rename" -> rename(sender, tokens);
            case "retype" -> retype(sender, tokens);
            case "tag" -> tag(sender, tokens);
            case "merge" -> merge(sender, tokens);
            default -> Commands.error(sender, USAGE);
        }
    }

    private void rename(CommandSender sender, List<Arguments.Token> tokens) {
        if (tokens.size() < 2) {
            Commands.error(sender, "Usage: /wc region rename <region> <new name>. Quote a name with spaces.");
            return;
        }
        Optional<Region> found = finder.find(sender, tokens.get(0).text());
        if (found.isEmpty()) {
            return;
        }
        String name;
        try {
            name = Arguments.oneName(tokens.subList(1, tokens.size()));
        } catch (IllegalArgumentException e) {
            Commands.error(sender, e.getMessage());
            return;
        }
        Region region = found.get();
        try {
            if (region.overlay()) {
                if (name.isBlank() || name.length() > WorldCoreService.MAX_NAME_LENGTH) {
                    throw new IllegalArgumentException("A region name must be 1 to "
                            + WorldCoreService.MAX_NAME_LENGTH + " characters.");
                }
                service.saveOverlay(region.id(), region.world(), name, region.type(), region.bounds(),
                        region.owner(), region.priority());
            } else {
                service.renameBase(region.id(), name);
            }
        } catch (IllegalArgumentException e) {
            Commands.error(sender, e.getMessage());
            return;
        }
        Replies.afterSave(service, mainThread, sender, "Renamed to " + name + ".");
        pluginNote(sender, region);
    }

    private void retype(CommandSender sender, List<Arguments.Token> tokens) {
        if (tokens.size() != 2) {
            Commands.error(sender, "Usage: /wc region retype <region> <namespace:name>");
            return;
        }
        Optional<Region> found = finder.find(sender, tokens.get(0).text());
        if (found.isEmpty()) {
            return;
        }
        Region region = found.get();
        if (region.overlay()) {
            Commands.error(sender, region.name() + " is an overlay. Only base regions have a type that can change.");
            return;
        }
        Key type;
        try {
            type = Key.parse(tokens.get(1).text());
            service.retypeBase(region.id(), type);
        } catch (IllegalArgumentException e) {
            Commands.error(sender, "That type is not allowed: " + e.getMessage());
            return;
        }
        Replies.afterSave(service, mainThread, sender, "Retyped " + region.name() + " to " + type + ".");
    }

    private void tag(CommandSender sender, List<Arguments.Token> tokens) {
        if (tokens.size() != 3 || !(tokens.get(1).text().equalsIgnoreCase("add")
                || tokens.get(1).text().equalsIgnoreCase("remove"))) {
            Commands.error(sender, "Usage: /wc region tag <region> <add|remove> <namespace:name>");
            return;
        }
        Optional<Region> found = finder.find(sender, tokens.get(0).text());
        if (found.isEmpty()) {
            return;
        }
        Region region = found.get();
        boolean add = tokens.get(1).text().equalsIgnoreCase("add");
        Key tag;
        try {
            tag = Key.parse(tokens.get(2).text());
        } catch (IllegalArgumentException e) {
            Commands.error(sender, "That tag is not allowed: " + e.getMessage());
            return;
        }
        if (!service.setTag(region.id(), tag, add)) {
            Commands.warn(sender, region.name() + (add ? " already has" : " does not have")
                    + " the tag " + tag + ". Nothing changed.");
            return;
        }
        Replies.afterSave(service, mainThread, sender,
                (add ? "Added the tag " : "Removed the tag ") + tag + " from " + region.name() + ".");
        pluginNote(sender, region);
    }

    private void merge(CommandSender sender, List<Arguments.Token> tokens) {
        if (tokens.size() != 2) {
            Commands.error(sender, "Usage: /wc region merge <survivor> <merged>");
            return;
        }
        Optional<Region> survivor = finder.find(sender, tokens.get(0).text());
        if (survivor.isEmpty()) {
            return;
        }
        Optional<Region> merged = finder.find(sender, tokens.get(1).text());
        if (merged.isEmpty()) {
            return;
        }
        try {
            service.checkMerge(survivor.get().id(), merged.get().id());
        } catch (IllegalArgumentException e) {
            Commands.error(sender, e.getMessage());
            return;
        }
        String action = "merge:" + survivor.get().id() + ":" + merged.get().id();
        if (!confirmations.confirm(sender, action)) {
            Commands.warn(sender, "Merging " + merged.get().name() + " into " + survivor.get().name()
                    + " cannot be undone. Its properties and conditions are deleted. Repeat the command within 30"
                    + " seconds to confirm.");
            return;
        }
        try {
            service.mergeBase(survivor.get().id(), merged.get().id());
        } catch (IllegalArgumentException e) {
            Commands.error(sender, e.getMessage());
            return;
        }
        Replies.afterSave(service, mainThread, sender,
                "Merged " + merged.get().name() + " into " + survivor.get().name() + ".");
    }

    /** Says that a plugin owns the region, and that the plugin may change it back. */
    private void pluginNote(CommandSender sender, Region region) {
        if (!region.overlay() || Region.OWNER_WORLDCORE.equals(region.owner())
                || Region.OWNER_ADMIN.equals(region.owner())) {
            return;
        }
        Commands.info(sender, "This overlay belongs to the plugin namespace " + region.owner()
                + ", which may change it back.");
    }
}
