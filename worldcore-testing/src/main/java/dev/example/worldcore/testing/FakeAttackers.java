package dev.example.worldcore.testing;

import dev.example.worldcore.api.Attackers;
import java.util.IdentityHashMap;
import java.util.Map;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Tameable;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;

/** Answers for shooters and pet owners, and for anything else what the test said with {@link #blame}. */
public final class FakeAttackers implements Attackers {

    private final Map<Entity, Entity> blamed = new IdentityHashMap<>();

    /** Makes someone responsible for what an entity does, such as lit TNT. */
    public void blame(Entity damager, Entity responsible) {
        blamed.put(damager, responsible);
    }

    @Override
    public Entity responsible(EntityDamageEvent event) {
        if (event.getDamageSource() != null && event.getDamageSource().getCausingEntity() != null) {
            return responsible(event.getDamageSource().getCausingEntity());
        }
        return event instanceof EntityDamageByEntityEvent byEntity ? responsible(byEntity.getDamager()) : null;
    }

    @Override
    public Entity responsible(Entity damager) {
        if (blamed.containsKey(damager)) {
            return blamed.get(damager);
        }
        if (damager instanceof Projectile projectile) {
            return projectile.getShooter() instanceof Entity shooter ? shooter : null;
        }
        return damager instanceof Tameable pet && pet.getOwner() instanceof Entity owner ? owner : damager;
    }

    @Override
    public Player whoSetOff(Location explosion) {
        return null;
    }

    @Override
    public Player killerOf(LivingEntity victim) {
        EntityDamageEvent finalBlow = victim.getLastDamageCause();
        return finalBlow != null && responsible(finalBlow) instanceof Player player && !player.equals(victim)
                ? player : victim.getKiller();
    }
}
