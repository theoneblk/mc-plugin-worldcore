package dev.example.worldcore.service;

import dev.example.worldcore.api.Notice;
import java.util.Objects;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;

/** Which players want entry messages and news. The choice is stored with the player. Main thread only. */
public final class Notices {

    /** The permission that lets a player receive notices. */
    public static final String PERMISSION = "worldcore.notices";

    /** Present when a player has turned notices off. */
    private static final NamespacedKey OPTED_OUT = new NamespacedKey("worldcore", "notices_off");

    private Notices() {
    }

    public static boolean wantedBy(Player player) {
        return player.hasPermission(PERMISSION) && !player.getPersistentDataContainer().has(OPTED_OUT);
    }

    public static void setEnabled(Player player, boolean enabled) {
        Objects.requireNonNull(player, "player");
        if (enabled) {
            player.getPersistentDataContainer().remove(OPTED_OUT);
        } else {
            player.getPersistentDataContainer().set(OPTED_OUT, PersistentDataType.BOOLEAN, true);
        }
    }

    static void publish(Notice notice) {
        boolean everyone = notice.audience() == Notice.Audience.EVERYONE;
        for (Player player : everyone ? Bukkit.getOnlinePlayers() : notice.players()) {
            if (notice.audience() == Notice.Audience.ANSWER || notice.about().contains(player.getUniqueId())
                    || wantedBy(player)) {
                show(notice, player);
            }
        }
        if (everyone && notice.chat() != null) {
            Bukkit.getConsoleSender().sendMessage(notice.chat());
        }
    }

    private static void show(Notice notice, Player player) {
        if (notice.chat() != null) {
            player.sendMessage(notice.chat());
        }
        if (notice.title() != null) {
            player.showTitle(notice.title());
        }
        if (notice.sound() != null) {
            player.playSound(notice.sound());
        }
    }
}
