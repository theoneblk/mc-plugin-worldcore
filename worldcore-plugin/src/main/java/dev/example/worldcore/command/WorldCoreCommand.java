package dev.example.worldcore.command;

import dev.example.worldcore.api.Commands;
import dev.example.worldcore.api.HistoryEvent;
import dev.example.worldcore.api.Key;
import dev.example.worldcore.api.Region;
import dev.example.worldcore.api.Stamped;
import dev.example.worldcore.service.Notices;
import dev.example.worldcore.service.WorldCoreService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/** The /worldcore command and its region subcommands. Output is built here; data comes from the service. */
public final class WorldCoreCommand implements TabExecutor {

    /** The permission that lets a sender read regions, their properties and their history. */
    public static final String VIEW = "worldcore.region.view";

    /** The permission for the status and namespace subcommands. Operators have it by default. */
    public static final String ADMIN = "worldcore.admin";

    /** The permission that lets a player choose whether entry messages and news are shown. */
    public static final String NOTICES = Notices.PERMISSION;

    private static final int PAGE_SIZE = 10;
    private static final String USAGE = "Usage: /worldcore region here | history <name|uuid> | info <name|uuid>"
            + " | list [page] | rename|retype|tag|merge ... | status | namespace list | namespace purge <namespace>"
            + " | pos1 | pos2 | overlay create|delete ... | settlement create|list|rename|resize|delete ..."
            + " | backup | notices <on|off>";
    private static final String USAGE_NOTICES = "Usage: /worldcore notices <on|off>";
    private static final List<String> REGION_EDITS = List.of("rename", "retype", "tag", "merge");
    private static final int HISTORY_LIMIT = 20;
    private static final DateTimeFormatter HISTORY_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());
    private static final Pattern UUID_TEXT = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    /** A region or overlay found by name, with the name of its world. */
    private record Named(Region region, String worldName) {
    }

    private final WorldCoreService service;
    private final Supplier<Collection<World>> loadedWorlds;
    private final Executor mainThread;
    private final BooleanSupplier enabled;
    private final Logger logger;
    private final AdminCommands admin;
    private final RegionCommands regionEdits;
    private final EditCompletions editCompletions;
    private final Selections selections = new Selections();
    private final SettlementCommands settlements;

    /**
     * Creates the command.
     *
     * @param service the service that holds the regions
     * @param loadedWorlds the worlds the server has loaded
     * @param mainThread runs a task on the server main thread; used for results that arrive from storage
     * @param enabled tells whether the plugin is still enabled
     * @param clock the current time in epoch milliseconds
     * @param logger receives the causes of failed history reads and purges
     * @param waitingChunks the number of chunks waiting for structure discovery, shown by the status
     */
    public WorldCoreCommand(WorldCoreService service, Supplier<Collection<World>> loadedWorlds,
                            Executor mainThread, BooleanSupplier enabled, LongSupplier clock, Logger logger,
                            IntSupplier waitingChunks) {
        this.service = Objects.requireNonNull(service, "service");
        this.loadedWorlds = Objects.requireNonNull(loadedWorlds, "loadedWorlds");
        this.mainThread = Objects.requireNonNull(mainThread, "mainThread");
        this.enabled = Objects.requireNonNull(enabled, "enabled");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.admin = new AdminCommands(service, mainThread, enabled, clock, logger, waitingChunks);
        this.editCompletions = new EditCompletions(service);
        this.regionEdits = new RegionCommands(service, mainThread, loadedWorlds, clock,
                sender -> Commands.allowed(sender, ADMIN));
        this.settlements = new SettlementCommands(service, mainThread, loadedWorlds,
                sender -> Commands.allowed(sender, ADMIN), selections, clock);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length < 1) {
            usage(sender);
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "region" -> region(sender, args);
            case "status" -> {
                if (!Commands.allowed(sender, ADMIN)) {
                    return true;
                }
                if (args.length == 1) {
                    admin.status(sender);
                } else {
                    usage(sender);
                }
            }
            case "namespace" -> {
                if (Commands.allowed(sender, ADMIN)) {
                    admin.namespace(sender, Arrays.copyOfRange(args, 1, args.length));
                }
            }
            case "notices" -> notices(sender, args);
            case "pos1" -> settlements.position(sender, 1);
            case "pos2" -> settlements.position(sender, 2);
            case "overlay", "settlement" -> settlements.handle(sender, args[0],
                    Arrays.copyOfRange(args, 1, args.length));
            case "backup" -> {
                if (Commands.allowed(sender, ADMIN)) {
                    if (args.length == 1) {
                        admin.backup(sender);
                    } else {
                        usage(sender);
                    }
                }
            }
            default -> usage(sender);
        }
        return true;
    }

    /**
     * Returns the listener that forgets a player's positions when the player quits. Register it with the server.
     *
     * @return the position store
     */
    public Selections selections() {
        return selections;
    }

    private void region(CommandSender sender, String[] args) {
        if (args.length >= 2 && REGION_EDITS.contains(args[1].toLowerCase(Locale.ROOT))) {
            regionEdits.handle(sender, args[1], Arrays.copyOfRange(args, 2, args.length));
            return;
        }
        if (!Commands.allowed(sender, VIEW)) {
            return;
        }
        if (args.length < 2) {
            usage(sender);
            return;
        }
        switch (args[1].toLowerCase(Locale.ROOT)) {
            case "here" -> {
                if (args.length == 2) {
                    here(sender);
                } else {
                    usage(sender);
                }
            }
            case "history" -> {
                if (args.length >= 3) {
                    history(sender, Arrays.copyOfRange(args, 2, args.length));
                } else {
                    usage(sender);
                }
            }
            case "info" -> {
                if (args.length >= 3) {
                    info(sender, Arrays.copyOfRange(args, 2, args.length));
                } else {
                    usage(sender);
                }
            }
            case "list" -> {
                if (args.length <= 3) {
                    list(sender, args.length == 3 ? args[2] : null);
                } else {
                    usage(sender);
                }
            }
            default -> usage(sender);
        }
    }

    // ------------------------------------------------------------- subcommands

    private void here(CommandSender sender) {
        Player player = Commands.player(sender);
        if (player == null) {
            return;
        }
        World world = player.getWorld();
        int x = player.getLocation().getBlockX();
        int y = player.getLocation().getBlockY();
        int z = player.getLocation().getBlockZ();
        Optional<Region> region = service.baseRegion(world.getUID(), x, z);
        List<Region> overlays = service.overlays(world.getUID(), x, y, z);
        if (region.isEmpty() && overlays.isEmpty()) {
            Commands.info(sender, "There is no region here.");
            return;
        }
        if (region.isPresent()) {
            describe(sender, region.get(), world.getName());
        }
        for (Region overlay : overlays) {
            describeOverlay(sender, overlay);
        }
    }

    private void info(CommandSender sender, String[] words) {
        String text = String.join(" ", words).trim();
        if (text.isEmpty()) {
            usage(sender);
            return;
        }
        if (UUID_TEXT.matcher(text).matches()) {
            UUID id = UUID.fromString(text);
            Optional<Region> region = service.region(id);
            if (region.isEmpty()) {
                Commands.error(sender, "No region has the id " + text + ".");
            } else {
                describe(sender, region.get(), worldName(region.get().world()));
            }
            return;
        }
        List<Named> found = namedRegions(sender, text);
        if (found.isEmpty()) {
            Commands.error(sender, "No region named " + text + ".");
            return;
        }
        for (Named match : found) {
            describe(sender, match.region(), match.worldName());
        }
    }

    private void list(CommandSender sender, String pageText) {
        World world = listWorld(sender);
        if (world == null) {
            Commands.error(sender, "There are no active worlds.");
            return;
        }
        List<Region> regions = new ArrayList<>(service.baseRegions(world.getUID()));
        int pages = Math.max(1, (regions.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int page = 1;
        if (pageText != null) {
            Integer parsed = parsePage(pageText);
            if (parsed == null || parsed < 1 || parsed > pages) {
                Commands.error(sender, "Page " + pageText + " does not exist. "
                        + world.getName() + " has " + pages + " page(s).");
                return;
            }
            page = parsed;
        }
        if (regions.isEmpty()) {
            Commands.info(sender, "There are no regions in " + world.getName() + ".");
            return;
        }
        sender.sendMessage(Component.text("Regions in " + world.getName() + " - page " + page + " of "
                + pages + " (" + regions.size() + " total)", NamedTextColor.GOLD, TextDecoration.BOLD));
        int from = (page - 1) * PAGE_SIZE;
        int to = Math.min(regions.size(), from + PAGE_SIZE);
        for (Region region : regions.subList(from, to)) {
            Commands.info(sender, "  " + region.name() + " - " + region.type());
        }
        if (page < pages) {
            Commands.reply(sender, "Next page: /worldcore region list " + (page + 1), NamedTextColor.DARK_GRAY);
        }
    }

    /** Shows the last 20 events of a region, newest first. The read happens on a storage thread. */
    private void history(CommandSender sender, String[] words) {
        String text = String.join(" ", words).trim();
        Optional<Region> region = findOne(sender, text);
        if (region.isEmpty()) {
            return;
        }
        String name = region.get().name();
        CompletableFuture<List<HistoryEvent>> read = service.history(region.get().id(), HISTORY_LIMIT);
        read.whenComplete((events, failure) -> mainThread.execute(() -> {
            if (!enabled.getAsBoolean()) {
                return;
            }
            if (failure != null) {
                Throwable cause = failure instanceof CompletionException && failure.getCause() != null
                        ? failure.getCause() : failure;
                logger.log(Level.WARNING, "Could not read the history of region " + name, cause);
                Commands.error(sender, "Could not read the history of " + name + ": " + cause.getMessage());
                return;
            }
            if (events.isEmpty()) {
                Commands.info(sender, "No history for " + name + ".");
                return;
            }
            sender.sendMessage(Component.text("History of " + name, NamedTextColor.GOLD, TextDecoration.BOLD));
            for (HistoryEvent event : events) {
                Commands.info(sender, "  " + HISTORY_TIME.format(Instant.ofEpochMilli(event.at()))
                        + "  " + event.type() + "  " + event.detail());
            }
        }));
    }

    /** Finds the one region a name or id refers to, telling the sender why there is none. */
    private Optional<Region> findOne(CommandSender sender, String text) {
        if (text.isEmpty()) {
            usage(sender);
            return Optional.empty();
        }
        if (UUID_TEXT.matcher(text).matches()) {
            Optional<Region> region = service.region(UUID.fromString(text));
            if (region.isEmpty()) {
                Commands.error(sender, "No region has the id " + text + ".");
            }
            return region;
        }
        List<Named> found = namedRegions(sender, text);
        if (found.isEmpty()) {
            Commands.error(sender, "No region named " + text + ".");
            return Optional.empty();
        }
        if (found.size() > 1) {
            Commands.error(sender, "More than one region is named " + text + "; use one of these ids instead:");
            for (Named match : found) {
                Commands.info(sender, "  " + match.region().name() + " - " + match.region().type()
                        + " - " + match.region().id() + " in " + match.worldName());
            }
            return Optional.empty();
        }
        return Optional.of(found.get(0).region());
    }

    /**
     * Finds the base regions and overlays whose name matches, ignoring case, in the candidate worlds.
     *
     * @param sender the sender, which decides the candidate worlds
     * @param text the name
     * @return the matches, base regions before overlays within each world
     */
    private List<Named> namedRegions(CommandSender sender, String text) {
        List<Named> found = new ArrayList<>();
        for (World world : candidateWorlds(sender)) {
            for (Region region : service.baseRegions(world.getUID())) {
                if (region.name().equalsIgnoreCase(text)) {
                    found.add(new Named(region, world.getName()));
                }
            }
            for (Region overlay : service.overlaysOf(world.getUID())) {
                if (overlay.name().equalsIgnoreCase(text)) {
                    found.add(new Named(overlay, world.getName()));
                }
            }
        }
        return found;
    }

    /** Turns entry messages and news on or off for the player. Players only. */
    private void notices(CommandSender sender, String[] args) {
        if (!Commands.allowed(sender, NOTICES)) {
            return;
        }
        Player player = Commands.player(sender);
        if (player == null) {
            return;
        }
        if (args.length != 2 || !(args[1].equalsIgnoreCase("on") || args[1].equalsIgnoreCase("off"))) {
            Commands.error(sender, USAGE_NOTICES);
            return;
        }
        boolean on = args[1].equalsIgnoreCase("on");
        Notices.setEnabled(player, on);
        Commands.info(sender, "Entry messages and news " + (on ? "on." : "off."));
    }

    // ----------------------------------------------------------------- output

    /** Shows a region or overlay, then its properties, then the properties of its world. */
    private void describe(CommandSender sender, Region region, String worldName) {
        String kind = region.overlay() ? "Overlay " : "Region ";
        sender.sendMessage(Component.text(kind + region.name(), NamedTextColor.GOLD, TextDecoration.BOLD));
        Commands.info(sender, "  Type: " + region.type());
        if (region.overlay()) {
            Commands.info(sender, "  Owner: " + region.owner());
        }
        Commands.info(sender, "  Id: " + region.id());
        Commands.info(sender, "  World: " + worldName);
        sendProperties(sender, kind.trim() + " properties", service.properties(region.id()));
        sendProperties(sender, "World properties", service.properties(region.world()));
    }

    /** Shows an overlay found at the player's position: its name, type, owner, id and then its properties. */
    private void describeOverlay(CommandSender sender, Region overlay) {
        sender.sendMessage(Component.text("Overlay " + overlay.name(), NamedTextColor.GOLD, TextDecoration.BOLD));
        Commands.info(sender, "  Type: " + overlay.type());
        Commands.info(sender, "  Owner: " + overlay.owner());
        Commands.info(sender, "  Id: " + overlay.id());
        sendProperties(sender, "Overlay properties", service.properties(overlay.id()));
    }

    private void sendProperties(CommandSender sender, String heading, Map<Key, Stamped<?>> properties) {
        Commands.reply(sender, heading, NamedTextColor.AQUA);
        if (properties.isEmpty()) {
            Commands.reply(sender, "  none", NamedTextColor.DARK_GRAY);
            return;
        }
        for (Map.Entry<Key, Stamped<?>> entry : properties.entrySet()) {
            Commands.info(sender, "  " + entry.getKey() + " = " + entry.getValue().value());
        }
    }

    private static void usage(CommandSender sender) {
        Commands.error(sender, USAGE);
    }

    // ---------------------------------------------------------------- lookups

    /** The worlds a name lookup covers: the player's world, or every active world for the console. */
    private List<World> candidateWorlds(CommandSender sender) {
        if (sender instanceof Player player) {
            return List.of(player.getWorld());
        }
        return activeWorlds();
    }

    /** The world a list covers: the player's world, or the first active world for the console. */
    private World listWorld(CommandSender sender) {
        if (sender instanceof Player player) {
            return player.getWorld();
        }
        List<World> active = activeWorlds();
        return active.isEmpty() ? null : active.get(0);
    }

    private List<World> activeWorlds() {
        List<World> active = new ArrayList<>();
        for (World world : loadedWorlds.get()) {
            if (service.partition(world.getUID()).isPresent()) {
                active.add(world);
            }
        }
        return active;
    }

    /** The name of a loaded world, or the id text if the world is not loaded. */
    private String worldName(UUID id) {
        for (World world : loadedWorlds.get()) {
            if (world.getUID().equals(id)) {
                return world.getName();
            }
        }
        return id.toString();
    }

    private static Integer parsePage(String text) {
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ------------------------------------------------------------ tab completion

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            List<String> roots = new ArrayList<>();
            if (sender.hasPermission(VIEW)) {
                roots.add("region");
            }
            if (sender.hasPermission(ADMIN)) {
                roots.addAll(List.of("backup", "namespace", "overlay", "settlement", "status"));
                if (sender instanceof Player) {
                    roots.addAll(List.of("pos1", "pos2"));
                }
            }
            if (sender instanceof Player && sender.hasPermission(NOTICES)) {
                roots.add("notices");
            }
            return Commands.complete(roots, args[0]);
        }
        if (args[0].equalsIgnoreCase("namespace")) {
            return sender.hasPermission(ADMIN)
                    ? admin.complete(Arrays.copyOfRange(args, 1, args.length)) : List.of();
        }
        if (args[0].equalsIgnoreCase("overlay") || args[0].equalsIgnoreCase("settlement")) {
            if (!sender.hasPermission(ADMIN)) {
                return List.of();
            }
            String[] words = Arrays.copyOfRange(args, 1, args.length);
            return args[0].equalsIgnoreCase("overlay") ? editCompletions.overlay(words, candidateWorlds(sender))
                    : editCompletions.settlement(words, candidateWorlds(sender));
        }
        if (args[0].equalsIgnoreCase("notices")) {
            return args.length == 2 && sender instanceof Player && sender.hasPermission(NOTICES)
                    ? Commands.complete(List.of("on", "off"), args[1]) : List.of();
        }
        if (!args[0].equalsIgnoreCase("region") || !sender.hasPermission(VIEW)) {
            return List.of();
        }
        if (args.length == 2) {
            List<String> subcommands = new ArrayList<>();
            if (sender instanceof Player) {
                subcommands.add("here");
            }
            subcommands.add("history");
            subcommands.add("info");
            subcommands.add("list");
            if (sender.hasPermission(ADMIN)) {
                subcommands.addAll(REGION_EDITS);
            }
            return Commands.complete(subcommands, args[1]);
        }
        if (REGION_EDITS.contains(args[1].toLowerCase(Locale.ROOT))) {
            return sender.hasPermission(ADMIN) ? editCompletions.region(
                    Arrays.copyOfRange(args, 1, args.length), candidateWorlds(sender)) : List.of();
        }
        if (args[1].equalsIgnoreCase("info") || args[1].equalsIgnoreCase("history")) {
            return completeName(sender, args);
        }
        return List.of();
    }

    /**
     * Completes a region name that may contain spaces. Only the word being typed is replaced, so each
     * suggestion is the next word of a matching name, after the words already typed.
     */
    private List<String> completeName(CommandSender sender, String[] args) {
        int priorCount = args.length - 3;
        String prior = String.join(" ", Arrays.copyOfRange(args, 2, args.length - 1));
        String current = args[args.length - 1];
        Set<String> suggestions = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (World world : candidateWorlds(sender)) {
            for (Region region : service.baseRegions(world.getUID())) {
                String[] words = region.name().split(" ");
                if (words.length <= priorCount) {
                    continue;
                }
                String head = String.join(" ", Arrays.copyOfRange(words, 0, priorCount));
                if (!head.equalsIgnoreCase(prior)) {
                    continue;
                }
                String next = words[priorCount];
                if (next.regionMatches(true, 0, current, 0, current.length())) {
                    suggestions.add(next);
                }
            }
        }
        return new ArrayList<>(suggestions);
    }
}
