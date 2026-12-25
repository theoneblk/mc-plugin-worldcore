package dev.example.worldcore.command;

import dev.example.worldcore.api.Commands;
import dev.example.worldcore.api.Region;
import dev.example.worldcore.service.WorldCoreService;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Finds the region a command names, by UUID or by name. A name is looked up in the sender's world, or in every
 * active world for the console. Says in plain words why nothing was found.
 */
final class RegionFinder {

    private static final Pattern UUID_TEXT = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private final WorldCoreService service;
    private final Supplier<Collection<World>> loadedWorlds;

    /**
     * Creates the finder.
     *
     * @param service the service that holds the regions
     * @param loadedWorlds the worlds the server has loaded
     */
    RegionFinder(WorldCoreService service, Supplier<Collection<World>> loadedWorlds) {
        this.service = Objects.requireNonNull(service, "service");
        this.loadedWorlds = Objects.requireNonNull(loadedWorlds, "loadedWorlds");
    }

    /**
     * Finds one region or overlay. A merged region's id gives its survivor.
     *
     * @param sender the sender, who is told about any failure
     * @param text a UUID or a name
     * @return the region, or empty after a message explains why there is none
     */
    Optional<Region> find(CommandSender sender, String text) {
        if (UUID_TEXT.matcher(text).matches()) {
            Optional<Region> region = service.region(UUID.fromString(text));
            if (region.isEmpty()) {
                Commands.error(sender, "No region has the id " + text + ".");
            }
            return region;
        }
        List<Region> matches = byName(sender, text);
        if (matches.isEmpty()) {
            Commands.error(sender, "No region is named " + text + " here. Use the id if you have it.");
            return Optional.empty();
        }
        if (matches.size() > 1) {
            Commands.error(sender, matches.size() + " regions are named " + text
                    + ". Use one of these ids instead, and nothing was changed:");
            for (Region region : matches) {
                Commands.info(sender, "  " + region.id() + " (" + (region.overlay() ? "overlay" : "base")
                        + ", owner " + region.owner() + ")");
            }
            return Optional.empty();
        }
        return Optional.of(matches.get(0));
    }

    private List<Region> byName(CommandSender sender, String text) {
        List<Region> matches = new ArrayList<>();
        for (World world : worldsOf(sender)) {
            for (Region region : service.baseRegions(world.getUID())) {
                if (region.name().equalsIgnoreCase(text)) {
                    matches.add(region);
                }
            }
            for (Region overlay : service.overlaysOf(world.getUID())) {
                if (overlay.name().equalsIgnoreCase(text)) {
                    matches.add(overlay);
                }
            }
        }
        return matches;
    }

    private List<World> worldsOf(CommandSender sender) {
        List<World> worlds = new ArrayList<>();
        if (sender instanceof Player player) {
            worlds.add(player.getWorld());
            return worlds;
        }
        for (World world : loadedWorlds.get()) {
            if (service.isWorldActive(world.getUID())) {
                worlds.add(world);
            }
        }
        return worlds;
    }
}
