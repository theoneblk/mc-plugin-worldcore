package dev.example.worldcore.api;

import java.math.BigDecimal;
import org.bukkit.entity.Player;

/**
 * The server's economy, from {@link WorldCore#economy}. Get it each time you need it, because an economy plugin
 * can start late or stop. Main thread only.
 */
public interface Economy {

    /**
     * Takes exactly this much from a player, or nothing.
     *
     * @return whether it was taken
     * @throws IllegalArgumentException if the amount is negative
     */
    boolean take(Player player, BigDecimal amount);

    /**
     * Pays a player.
     *
     * @return whether they have it now
     * @throws IllegalArgumentException if the amount is negative
     */
    boolean give(Player player, BigDecimal amount);

    /** Writes an amount the way the economy does, such as "$200". */
    String format(BigDecimal amount);
}
