package dev.example.worldcore.api;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** What every command needs: coloured replies, the usual checks and tab completion. */
public final class Commands {

    private Commands() {
    }

    /** Red: the command did not work. */
    public static void error(CommandSender to, String text) {
        reply(to, text, NamedTextColor.RED);
    }

    /** Yellow: it worked, but something needs attention. */
    public static void warn(CommandSender to, String text) {
        reply(to, text, NamedTextColor.YELLOW);
    }

    /** Green: it worked. */
    public static void success(CommandSender to, String text) {
        reply(to, text, NamedTextColor.GREEN);
    }

    /** Gray: details. */
    public static void info(CommandSender to, String text) {
        reply(to, text, NamedTextColor.GRAY);
    }

    public static void reply(CommandSender to, String text, TextColor color) {
        to.sendMessage(Component.text(text, color));
    }

    /** @return whether the sender has the permission; if not, they have been told */
    public static boolean allowed(CommandSender sender, String permission) {
        if (sender.hasPermission(permission)) {
            return true;
        }
        error(sender, "You do not have permission to do that.");
        return false;
    }

    /** @return the sender if they are a player, or null after telling them only players can do this */
    public static Player player(CommandSender sender) {
        if (sender instanceof Player player) {
            return player;
        }
        error(sender, "Only players can use this.");
        return null;
    }

    /** @return the sender if they are a player with the permission, or null after telling them what is wrong */
    public static Player player(CommandSender sender, String permission) {
        return allowed(sender, permission) ? player(sender) : null;
    }

    /**
     * Finds the player an admin or player typed, who may be offline.
     *
     * @param lookup finds an id by name, such as {@link WorldCore#playerId}
     * @return the id, or null after telling the sender the player is unknown
     */
    public static UUID knownPlayer(CommandSender sender, String name, Function<String, Optional<UUID>> lookup) {
        UUID player = lookup.apply(name).orElse(null);
        if (player == null) {
            error(sender, "Unknown player: " + name + " (they must have joined this server before).");
        }
        return player;
    }

    /** @return the options that start with what was typed, ignoring case, in the same order */
    public static List<String> complete(Collection<String> options, String typed) {
        return options.stream()
                .filter(option -> option.regionMatches(true, 0, typed, 0, typed.length()))
                .toList();
    }

    /** Reads and applies {@code config.yml} again. */
    @FunctionalInterface
    public interface Reload {

        /**
         * @return what the admin should know, such as unknown settings
         * @throws ConfigException if the file can't be used; the previous settings then stay in use
         */
        List<String> run() throws ConfigException;
    }

    /** Reloads the configuration and tells the sender how it went. */
    public static void reload(CommandSender sender, Reload reload) {
        List<String> warnings;
        try {
            warnings = reload.run();
        } catch (ConfigException e) {
            error(sender, "Reload failed; keeping the previous configuration:");
            e.errors().forEach(problem -> error(sender, " - " + problem));
            return;
        }
        if (warnings.isEmpty()) {
            success(sender, "Configuration reloaded.");
        } else {
            warn(sender, "Configuration reloaded, with warnings:");
            warnings.forEach(warning -> warn(sender, " - " + warning));
        }
    }
}
