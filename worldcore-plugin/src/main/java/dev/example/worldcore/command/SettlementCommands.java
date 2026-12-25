package dev.example.worldcore.command;

import dev.example.worldcore.api.Box;
import dev.example.worldcore.api.Commands;
import dev.example.worldcore.api.Key;
import dev.example.worldcore.api.Region;
import dev.example.worldcore.api.WorldCore;
import dev.example.worldcore.service.WorldCoreService;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * The administrator commands for positions, overlays and settlements. Each one needs the worldcore.admin
 * permission. Boxes come from the two positions a player set with {@code /wc pos1} and {@code /wc pos2}.
 */
final class SettlementCommands {

    private static final int PAGE_SIZE = 10;
    private static final String OWNER_NOTE = "This %s belongs to the plugin namespace %s, which may change it back.";
    private static final String USAGE_OVERLAY = "Usage: /wc overlay create <name> <namespace:name type>"
            + " | overlay delete <overlay>. Quote a name with spaces, such as \"Old Camp\".";
    private static final String USAGE_SETTLEMENT = "Usage: /wc settlement create <name> | list [page]"
            + " | rename <settlement> <new name> | resize <settlement> | delete <settlement>."
            + " Quote a name with spaces, such as \"Old Camp\".";

    private final WorldCoreService service;
    private final Executor mainThread;
    private final Supplier<Collection<World>> loadedWorlds;
    private final Predicate<CommandSender> admin;
    private final Selections selections;
    private final RegionFinder finder;
    private final Confirmations confirmations;

    /**
     * Creates the commands.
     *
     * @param service the service that holds the regions
     * @param mainThread runs replies on the main thread
     * @param loadedWorlds the worlds the server has loaded
     * @param admin tells whether the sender has the admin permission
     * @param selections the positions players have set
     * @param clock the current time in epoch milliseconds
     */
    SettlementCommands(WorldCoreService service, Executor mainThread, Supplier<Collection<World>> loadedWorlds,
                       Predicate<CommandSender> admin, Selections selections, LongSupplier clock) {
        this.service = Objects.requireNonNull(service, "service");
        this.mainThread = Objects.requireNonNull(mainThread, "mainThread");
        this.loadedWorlds = Objects.requireNonNull(loadedWorlds, "loadedWorlds");
        this.admin = Objects.requireNonNull(admin, "admin");
        this.selections = Objects.requireNonNull(selections, "selections");
        this.finder = new RegionFinder(service, loadedWorlds);
        this.confirmations = new Confirmations(clock);
    }

    /**
     * Sets position 1 or 2 to the player's block.
     *
     * @param sender the sender, which must be a player with the admin permission
     * @param slot 1 or 2
     */
    void position(CommandSender sender, int slot) {
        if (!admin.test(sender)) {
            return;
        }
        Player player = Commands.player(sender);
        if (player == null) {
            return;
        }
        World world = player.getWorld();
        int x = player.getLocation().getBlockX();
        int y = player.getLocation().getBlockY();
        int z = player.getLocation().getBlockZ();
        selections.set(player.getUniqueId(), slot, new Selections.Position(world.getUID(), x, y, z));
        Commands.success(sender, "Position " + slot + " set to " + x + ", " + y + ", " + z + " in " + world.getName()
                + ".");
    }

    /**
     * Runs an overlay or settlement subcommand.
     *
     * @param sender the sender
     * @param kind overlay or settlement
     * @param words the words after the kind
     */
    void handle(CommandSender sender, String kind, String[] words) {
        if (!admin.test(sender)) {
            return;
        }
        List<Arguments.Token> tokens;
        try {
            tokens = Arguments.split(String.join(" ", words).trim());
        } catch (IllegalArgumentException e) {
            Commands.error(sender, e.getMessage());
            return;
        }
        boolean overlay = "overlay".equals(kind.toLowerCase(Locale.ROOT));
        if (tokens.isEmpty()) {
            Commands.error(sender, overlay ? USAGE_OVERLAY : USAGE_SETTLEMENT);
            return;
        }
        String action = tokens.get(0).text().toLowerCase(Locale.ROOT);
        List<Arguments.Token> rest = tokens.subList(1, tokens.size());
        if (overlay) {
            switch (action) {
                case "create" -> overlayCreate(sender, rest);
                case "delete" -> overlayDelete(sender, rest);
                default -> Commands.error(sender, USAGE_OVERLAY);
            }
        } else {
            switch (action) {
                case "create" -> settlementCreate(sender, rest);
                case "list" -> settlementList(sender, rest);
                case "rename" -> settlementRename(sender, rest);
                case "resize" -> settlementResize(sender, rest);
                case "delete" -> settlementDelete(sender, rest);
                default -> Commands.error(sender, USAGE_SETTLEMENT);
            }
        }
    }

    private void overlayCreate(CommandSender sender, List<Arguments.Token> rest) {
        if (rest.size() > 2) {
            Commands.error(sender, "Put a name with spaces in quotes, such as \"Old Camp\".");
            return;
        }
        if (rest.size() != 2) {
            Commands.error(sender, USAGE_OVERLAY);
            return;
        }
        Key type;
        try {
            type = Key.parse(rest.get(1).text());
        } catch (IllegalArgumentException e) {
            Commands.error(sender, "That type is not allowed: " + e.getMessage());
            return;
        }
        if (WorldCore.SETTLEMENT.equals(type)) {
            Commands.error(sender, "Settlements are made with /wc settlement create <name>.");
            return;
        }
        Optional<Selections.Position[]> corners = corners(sender);
        if (corners.isEmpty()) {
            return;
        }
        Selections.Position[] pair = corners.get();
        String name = rest.get(0).text();
        try {
            Region created = service.saveOverlay(null, pair[0].world(), name, type, box(pair), Region.OWNER_ADMIN, 0);
            Replies.afterSave(service, mainThread, sender, "Created the overlay " + created.name() + " of type "
                    + type + ".");
        } catch (IllegalArgumentException e) {
            Commands.error(sender, e.getMessage());
        }
    }

    private void overlayDelete(CommandSender sender, List<Arguments.Token> rest) {
        if (rest.size() != 1) {
            Commands.error(sender, USAGE_OVERLAY);
            return;
        }
        Optional<Region> found = finder.find(sender, rest.get(0).text());
        if (found.isEmpty()) {
            return;
        }
        Region overlay = found.get();
        if (!overlay.overlay()) {
            Commands.error(sender, overlay.name() + " is a base region, not an overlay.");
            return;
        }
        if (WorldCore.SETTLEMENT.equals(overlay.type())) {
            Commands.error(sender, overlay.name() + " is a settlement. Use /wc settlement delete "
                    + overlay.name() + " instead.");
            return;
        }
        service.removeOverlay(overlay.id());
        Replies.afterSave(service, mainThread, sender, "Deleted the overlay " + overlay.name() + ".");
        pluginNote(sender, overlay, "overlay");
    }

    private void settlementCreate(CommandSender sender, List<Arguments.Token> rest) {
        String name;
        try {
            name = Arguments.oneName(rest);
        } catch (IllegalArgumentException e) {
            Commands.error(sender, USAGE_SETTLEMENT);
            return;
        }
        Optional<Selections.Position[]> corners = corners(sender);
        if (corners.isEmpty()) {
            return;
        }
        Selections.Position[] pair = corners.get();
        Box box = box(pair);
        try {
            Region created = service.saveOverlay(null, pair[0].world(), name, WorldCore.SETTLEMENT, box,
                    Region.OWNER_ADMIN, 0);
            Replies.afterSave(service, mainThread, sender, "Created the settlement " + created.name() + "."
                    + overlapNote(created.world(), box, created.id()));
        } catch (IllegalArgumentException e) {
            Commands.error(sender, e.getMessage());
        }
    }

    private void settlementList(CommandSender sender, List<Arguments.Token> rest) {
        int page = 1;
        if (rest.size() > 1) {
            Commands.error(sender, USAGE_SETTLEMENT);
            return;
        }
        if (rest.size() == 1) {
            try {
                page = Math.max(1, Integer.parseInt(rest.get(0).text()));
            } catch (NumberFormatException e) {
                Commands.error(sender, "The page must be a number.");
                return;
            }
        }
        List<Region> settlements = new ArrayList<>();
        for (World world : loadedWorlds.get()) {
            for (Region overlay : service.overlaysOf(world.getUID())) {
                if (WorldCore.SETTLEMENT.equals(overlay.type())) {
                    settlements.add(overlay);
                }
            }
        }
        settlements.sort(Comparator.comparing(Region::name).thenComparing(region -> region.id().toString()));
        int pages = Math.max(1, (settlements.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        if (page > pages) {
            Commands.error(sender, "There is no page " + page + ". There are " + pages + ".");
            return;
        }
        Commands.reply(sender, "Settlements - page " + page + " of " + pages + " (" + settlements.size() + " total)", NamedTextColor.GOLD);
        int from = (page - 1) * PAGE_SIZE;
        for (Region settlement : settlements.subList(from, Math.min(settlements.size(), from + PAGE_SIZE))) {
            Commands.info(sender, "  " + settlement.name() + " - owner " + settlement.owner() + ", world "
                    + worldName(settlement.world()) + ", id " + settlement.id());
        }
    }

    private void settlementRename(CommandSender sender, List<Arguments.Token> rest) {
        if (rest.size() < 2) {
            Commands.error(sender, USAGE_SETTLEMENT);
            return;
        }
        Optional<Region> found = settlementNamed(sender, rest.get(0).text());
        if (found.isEmpty()) {
            return;
        }
        String name;
        try {
            name = Arguments.oneName(rest.subList(1, rest.size()));
        } catch (IllegalArgumentException e) {
            Commands.error(sender, e.getMessage());
            return;
        }
        Region settlement = found.get();
        try {
            service.saveOverlay(settlement.id(), settlement.world(), name, settlement.type(), settlement.bounds(),
                    settlement.owner(), settlement.priority());
        } catch (IllegalArgumentException e) {
            Commands.error(sender, e.getMessage());
            return;
        }
        Replies.afterSave(service, mainThread, sender, "Renamed the settlement to " + name + ".");
        pluginNote(sender, settlement, "settlement");
    }

    private void settlementResize(CommandSender sender, List<Arguments.Token> rest) {
        if (rest.size() != 1) {
            Commands.error(sender, USAGE_SETTLEMENT);
            return;
        }
        Optional<Region> found = settlementNamed(sender, rest.get(0).text());
        if (found.isEmpty()) {
            return;
        }
        Optional<Selections.Position[]> corners = corners(sender);
        if (corners.isEmpty()) {
            return;
        }
        Selections.Position[] pair = corners.get();
        Region settlement = found.get();
        if (!pair[0].world().equals(settlement.world())) {
            Commands.error(sender, "The positions must be in the world of " + settlement.name() + ", "
                    + worldName(settlement.world()) + ".");
            return;
        }
        Box box = box(pair);
        try {
            service.resizeSettlement(settlement.id(), box);
            Replies.afterSave(service, mainThread, sender, "Resized the settlement " + settlement.name() + "."
                    + overlapNote(settlement.world(), box, settlement.id()));
        } catch (IllegalArgumentException e) {
            Commands.error(sender, e.getMessage());
            return;
        }
        pluginNote(sender, settlement, "settlement");
    }

    private void settlementDelete(CommandSender sender, List<Arguments.Token> rest) {
        if (rest.size() != 1) {
            Commands.error(sender, USAGE_SETTLEMENT);
            return;
        }
        Optional<Region> found = settlementNamed(sender, rest.get(0).text());
        if (found.isEmpty()) {
            return;
        }
        Region settlement = found.get();
        if (!confirmations.confirm(sender, "settlement-delete:" + settlement.id())) {
            Commands.warn(sender, "Deleting the settlement " + settlement.name() + " cannot be undone. Repeat the"
                    + " command within 30 seconds to confirm.");
            return;
        }
        service.removeOverlay(settlement.id());
        Replies.afterSave(service, mainThread, sender, "Deleted the settlement " + settlement.name() + ".");
        pluginNote(sender, settlement, "settlement");
    }

    /** Finds a region by name or id and checks that it is a settlement. */
    private Optional<Region> settlementNamed(CommandSender sender, String text) {
        Optional<Region> found = finder.find(sender, text);
        if (found.isEmpty()) {
            return found;
        }
        if (!WorldCore.SETTLEMENT.equals(found.get().type())) {
            Commands.error(sender, found.get().name() + " is not a settlement.");
            return Optional.empty();
        }
        return found;
    }

    /** Returns the two positions, or empty after a message if they are missing or in different worlds. */
    private Optional<Selections.Position[]> corners(CommandSender sender) {
        Player player = Commands.player(sender);
        if (player == null) {
            return Optional.empty();
        }
        Optional<Selections.Position> one = selections.get(player.getUniqueId(), 1);
        Optional<Selections.Position> two = selections.get(player.getUniqueId(), 2);
        if (one.isEmpty() || two.isEmpty()) {
            Commands.error(sender, "Set both positions first with /wc pos1 and /wc pos2.");
            return Optional.empty();
        }
        if (!one.get().world().equals(two.get().world())) {
            Commands.error(sender, "The two positions must be in the same world.");
            return Optional.empty();
        }
        return Optional.of(new Selections.Position[] {one.get(), two.get()});
    }

    private static Box box(Selections.Position[] pair) {
        Selections.Position a = pair[0];
        Selections.Position b = pair[1];
        return new Box(Math.min(a.x(), b.x()), Math.min(a.y(), b.y()), Math.min(a.z(), b.z()),
                Math.max(a.x(), b.x()), Math.max(a.y(), b.y()), Math.max(a.z(), b.z()));
    }

    /** Names the other settlements that a box overlaps, or returns an empty string. */
    private String overlapNote(UUID world, Box box, UUID except) {
        List<String> names = new ArrayList<>();
        for (Region overlay : service.overlaysOf(world)) {
            if (WorldCore.SETTLEMENT.equals(overlay.type()) && !overlay.id().equals(except)
                    && overlay.bounds().intersects(box)) {
                names.add(overlay.name());
            }
        }
        return names.isEmpty() ? "" : " It overlaps " + String.join(", ", names) + ".";
    }

    /** Says that a plugin owns the region, and that the plugin may change it back. */
    private void pluginNote(CommandSender sender, Region region, String kind) {
        if (Region.OWNER_WORLDCORE.equals(region.owner()) || Region.OWNER_ADMIN.equals(region.owner())) {
            return;
        }
        Commands.info(sender, String.format(OWNER_NOTE, kind, region.owner()));
    }

    private String worldName(UUID world) {
        for (World loaded : loadedWorlds.get()) {
            if (loaded.getUID().equals(world)) {
                return loaded.getName();
            }
        }
        return world.toString();
    }
}
