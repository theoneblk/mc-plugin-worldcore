package dev.example.worldcore.api;

import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;

/**
 * Says who is behind damage, a kill or an explosion. It follows arrows, thrown potions, pets, lightning,
 * TNT, TNT minecarts, end crystals, beds and respawn anchors back to whoever used them. TNT that redstone
 * lit counts for whoever placed it since the server started. Only online players are found. Main thread only.
 *
 * <p>Whether a player should be held to account, such as one in creative mode, is up to the caller.
 */
public interface Attackers {

    /** Whoever is behind this damage, be it a player or a mob; null if nobody is known to be. */
    Entity responsible(EntityDamageEvent event);

    /**
     * Whoever shot the projectile, threw the lingering potion, lit the TNT, summoned the lightning, set off
     * the minecart or crystal, or owns the pet; otherwise the entity itself. Null if nobody is known.
     */
    Entity responsible(Entity damager);

    /** The player who used the bed or respawn anchor that is exploding here right now, or null. */
    Player whoSetOff(Location explosion);

    /** The player behind the final blow, or else the one the game credits for hitting the victim just before. */
    Player killerOf(LivingEntity victim);
}
