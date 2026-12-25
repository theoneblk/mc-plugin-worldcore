package dev.example.worldcore.world;

import dev.example.worldcore.api.Attackers;

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Bed;
import org.bukkit.block.data.type.RespawnAnchor;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LightningStrike;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.minecart.ExplosiveMinecart;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPlaceEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.vehicle.VehicleDestroyEvent;
import org.bukkit.persistence.PersistentDataType;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.IntSupplier;

/**
 * Resolves who is responsible for damage and explosions. The game doesn't say
 * who is behind TNT lit by redstone, a TNT minecart, an end crystal, a bed, or a respawn anchor, so
 * this listens for what sets them off. Only online players are found.
 */
public final class AttackerTracker implements Attackers, Listener {

    /** A bed's explosion can be centered on its other half. */
    private static final double SAME_EXPLOSION_DISTANCE_SQUARED = 2 * 2;

    private record Click(Player player, Location at, int tick) {
    }

    private static final int MAX_REMEMBERED_TNT = 10_000;

    private record Position(UUID world, int x, int y, int z) {
        static Position of(Block block) {
            return new Position(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
        }
    }

    private final NamespacedKey setOffByKey;
    private final IntSupplier currentTick;
    private final Function<UUID, Player> onlinePlayer;
    /** The latest use of a bed or respawn anchor; if it explodes, it does so right away. */
    private Click lastClick;
    /** Who placed TNT that hasn't been lit yet, forgetting the oldest. Only since the server started. */
    private final Map<Position, UUID> placedTnt = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Position, UUID> eldest) {
            return size() > MAX_REMEMBERED_TNT;
        }
    };

    public AttackerTracker(NamespacedKey setOffByKey, IntSupplier currentTick, Function<UUID, Player> onlinePlayer) {
        this.setOffByKey = setOffByKey;
        this.currentTick = currentTick;
        this.onlinePlayer = onlinePlayer;
    }

    @Override
    public Entity responsible(EntityDamageEvent event) {
        if (event instanceof EntityDamageByEntityEvent byEntity) {
            Entity cause = responsible(event.getDamageSource().getCausingEntity());
            return cause != null ? cause : responsible(byEntity.getDamager());
        }
        if (event instanceof EntityDamageByBlockEvent byBlock
                && event.getCause() == EntityDamageEvent.DamageCause.BLOCK_EXPLOSION) {
            BlockState exploded = byBlock.getDamagerBlockState();
            return exploded == null ? null : whoSetOff(exploded.getLocation());
        }
        return null;
    }

    @Override
    public Entity responsible(Entity damager) {
        return switch (damager) {
            case Projectile projectile -> projectile.getShooter() instanceof Entity shooter ? shooter : null;
            case AreaEffectCloud cloud -> cloud.getSource() instanceof Entity thrower ? thrower : null;
            // Shooting TNT can make the arrow its source.
            case TNTPrimed tnt when tnt.getSource() != null && !(tnt.getSource() instanceof TNTPrimed) ->
                    responsible(tnt.getSource());
            case TNTPrimed tnt -> setOffBy(tnt);
            case LightningStrike lightning -> lightning.getCausingEntity();
            case ExplosiveMinecart minecart -> setOffBy(minecart);
            case EnderCrystal crystal -> setOffBy(crystal);
            case Tameable pet when pet.getOwner() instanceof Entity owner -> owner;
            case null, default -> damager;
        };
    }

    @Override
    public Player whoSetOff(Location explosion) {
        Click click = lastClick;
        return click != null && click.tick() == currentTick.getAsInt()
                && click.at().getWorld().equals(explosion.getWorld())
                && click.at().distanceSquared(explosion) <= SAME_EXPLOSION_DISTANCE_SQUARED ? click.player() : null;
    }

    @Override
    public Player killerOf(LivingEntity victim) {
        EntityDamageEvent finalBlow = victim.getLastDamageCause();
        // Blowing yourself up doesn't take the credit away from whoever was attacking you.
        return finalBlow != null && responsible(finalBlow) instanceof Player player && !player.equals(victim)
                ? player : victim.getKiller();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(EntityPlaceEvent event) {
        if (event.getEntity() instanceof ExplosiveMinecart && event.getPlayer() != null) {
            setOff(event.getEntity(), event.getPlayer()); // unless someone else does first; see below
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlaceTnt(BlockPlaceEvent event) {
        if (event.getBlockPlaced().getType() != Material.TNT) {
            return;
        }
        Position at = Position.of(event.getBlockPlaced());
        placedTnt.remove(at); // so that it counts as the newest again
        placedTnt.put(at, event.getPlayer().getUniqueId());
    }

    /** Lit TNT appears where its block was. If nobody lit it, redstone did, for whoever placed it. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onTntLit(EntityAddToWorldEvent event) {
        if (!(event.getEntity() instanceof TNTPrimed tnt) || placedTnt.isEmpty()) {
            return;
        }
        UUID placer = placedTnt.remove(Position.of(tnt.getLocation().getBlock()));
        if (placer != null && tnt.getSource() == null) {
            tnt.getPersistentDataContainer().set(setOffByKey, PersistentDataType.STRING, placer.toString());
        }
    }

    /** A burning arrow makes a TNT minecart explode. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onProjectileHit(ProjectileHitEvent event) {
        if (event.getHitEntity() instanceof ExplosiveMinecart minecart && event.getEntity().getFireTicks() > 0) {
            setOff(minecart, responsible(event.getEntity()));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMinecartDestroyed(VehicleDestroyEvent event) {
        if (event.getVehicle() instanceof ExplosiveMinecart minecart) {
            setOff(minecart, responsible(event.getAttacker()));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCrystalHit(EntityDamageEvent event) {
        if (event.getEntity() instanceof EnderCrystal crystal) {
            setOff(crystal, responsible(event));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onUse(PlayerInteractEvent event) {
        if (event.getClickedBlock() == null || !event.getAction().isRightClick()
                || event.useInteractedBlock() == Event.Result.DENY) {
            return;
        }
        BlockData clicked = event.getClickedBlock().getBlockData();
        if (clicked instanceof Bed || clicked instanceof RespawnAnchor) {
            lastClick = new Click(event.getPlayer(), event.getClickedBlock().getLocation(), currentTick.getAsInt());
        }
    }

    /** Nobody known (null) changes nothing; a mob takes the blame off whoever had it. */
    private void setOff(Entity explosive, Entity by) {
        if (by instanceof Player player) {
            explosive.getPersistentDataContainer().set(setOffByKey, PersistentDataType.STRING,
                    player.getUniqueId().toString());
        } else if (by != null) {
            explosive.getPersistentDataContainer().remove(setOffByKey);
        }
    }

    private Player setOffBy(Entity explosive) {
        String player = explosive.getPersistentDataContainer().get(setOffByKey, PersistentDataType.STRING);
        return player == null ? null : onlinePlayer.apply(UUID.fromString(player));
    }
}
