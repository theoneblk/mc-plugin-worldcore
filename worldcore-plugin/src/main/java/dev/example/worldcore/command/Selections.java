package dev.example.worldcore.command;

import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The two block positions each player set with {@code /wc pos1} and {@code /wc pos2}. Kept in memory and
 * forgotten when the player quits. Main thread only.
 */
public final class Selections implements Listener {

    /**
     * A block position in a world.
     *
     * @param world the world's id
     * @param x the block column
     * @param y the block height
     * @param z the block row
     */
    public record Position(UUID world, int x, int y, int z) {
    }

    private final Map<UUID, Position> first = new HashMap<>();
    private final Map<UUID, Position> second = new HashMap<>();

    /**
     * Sets one of a player's two positions.
     *
     * @param player the player's id
     * @param slot 1 or 2
     * @param position the position
     */
    void set(UUID player, int slot, Position position) {
        (slot == 1 ? first : second).put(player, position);
    }

    /**
     * Returns one of a player's two positions.
     *
     * @param player the player's id
     * @param slot 1 or 2
     * @return the position, if it is set
     */
    Optional<Position> get(UUID player, int slot) {
        return Optional.ofNullable((slot == 1 ? first : second).get(player));
    }

    /** Forgets both positions of a player who quits. */
    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID player = event.getPlayer().getUniqueId();
        first.remove(player);
        second.remove(player);
    }
}
