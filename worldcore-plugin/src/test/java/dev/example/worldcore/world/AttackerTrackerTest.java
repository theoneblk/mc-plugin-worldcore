package dev.example.worldcore.world;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.type.RespawnAnchor;
import org.bukkit.damage.DamageSource;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LightningStrike;
import org.bukkit.entity.Player;
import org.bukkit.entity.Skeleton;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.Villager;
import org.bukkit.entity.Wolf;
import org.bukkit.entity.minecart.ExplosiveMinecart;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.entity.EntityPlaceEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.junit.jupiter.api.Test;

@SuppressWarnings("removal") // event constructors, which only the server is meant to call
class AttackerTrackerTest {

    private final Map<UUID, Player> online = new HashMap<>();
    private int tick = 100;
    private final AttackerTracker attackers = new AttackerTracker(new NamespacedKey("worldcore", "set_off_by"), () -> tick,
            online::get);

    private final Player alex = player();
    private final Player steve = player();
    private final World world = fake(World.class, Map.of());

    /** Answers the given methods with the given values, and everything else with null, 0, or false. */
    private static <T> T fake(Class<T> type, Map<String, Object> answers) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (self, method, args) -> {
            if (answers.containsKey(method.getName())) {
                return answers.get(method.getName());
            }
            return switch (method.getName()) {
                case "equals" -> self == args[0];
                case "hashCode" -> System.identityHashCode(self);
                case "toString" -> type.getSimpleName();
                default -> method.getReturnType() == boolean.class ? (Object) false
                        : method.getReturnType() == int.class ? (Object) 0 : null;
            };
        }));
    }

    private Player player() {
        UUID id = UUID.randomUUID();
        Player player = fake(Player.class, Map.of("getUniqueId", id, "getGameMode", GameMode.SURVIVAL));
        online.put(id, player);
        return player;
    }

    private static <T> T withData(Class<T> type) {
        return withData(type, Map.of());
    }

    private static <T> T withData(Class<T> type, Map<String, Object> answers) {
        Map<Object, Object> data = new HashMap<>();
        PersistentDataContainer container = (PersistentDataContainer) Proxy.newProxyInstance(
                type.getClassLoader(), new Class<?>[] {PersistentDataContainer.class}, (self, method, args) ->
                        switch (method.getName()) {
                            case "set" -> {
                                data.put(args[0], args[2]);
                                yield null;
                            }
                            case "get" -> data.get(args[0]);
                            case "remove" -> {
                                data.remove(args[0]);
                                yield null;
                            }
                            default -> throw new UnsupportedOperationException(method.getName());
                        });
        Map<String, Object> all = new HashMap<>(answers);
        all.put("getPersistentDataContainer", container);
        return fake(type, all);
    }

    private static EntityDamageByEntityEvent hit(Entity damager, Entity victim, Entity cause) {
        DamageSource source = fake(DamageSource.class, cause == null ? Map.of() : Map.of("getCausingEntity", cause));
        return new EntityDamageByEntityEvent(damager, victim, DamageCause.ENTITY_EXPLOSION, source, 5.0);
    }

    private static Villager villager() {
        return fake(Villager.class, Map.of());
    }



    @Test
    void tracesLightningPetsAndWhatTheGameKnows() {
        assertSame(alex, attackers.responsible(fake(LightningStrike.class, Map.of("getCausingEntity", alex))));
        Wolf wolf = fake(Wolf.class, Map.of("getOwner", alex));
        assertSame(alex, attackers.responsible(hit(wolf, villager(), wolf)));
        assertSame(alex, attackers.responsible(hit(withData(EnderCrystal.class), villager(), alex)));
        assertNull(attackers.responsible(hit(withData(EnderCrystal.class), villager(), null)));
    }

    @Test
    void aCrystalCountsForWhoeverHitItAlsoThroughAnotherCrystal() {
        EnderCrystal first = withData(EnderCrystal.class);
        EnderCrystal second = withData(EnderCrystal.class);
        attackers.onCrystalHit(hit(alex, first, alex));
        attackers.onCrystalHit(hit(first, second, null));
        assertSame(alex, attackers.responsible(first));
        assertSame(alex, attackers.responsible(second));
    }

    @Test
    void aMinecartCountsForItsPlacerUnlessSomeoneElseSetItOff() {
        ExplosiveMinecart minecart = withData(ExplosiveMinecart.class);
        assertNull(attackers.responsible(minecart));
        attackers.onPlace(new EntityPlaceEvent(minecart, alex, fake(Block.class, Map.of()), BlockFace.UP));
        assertSame(alex, attackers.responsible(minecart));

        attackers.onProjectileHit(new ProjectileHitEvent(fake(Arrow.class, Map.of("getShooter", steve)), minecart));
        assertSame(alex, attackers.responsible(minecart), "an arrow that isn't burning doesn't set it off");
        attackers.onProjectileHit(new ProjectileHitEvent(
                fake(Arrow.class, Map.of("getShooter", steve, "getFireTicks", 20)), minecart));
        assertSame(steve, attackers.responsible(minecart));

        attackers.onProjectileHit(new ProjectileHitEvent(fake(Arrow.class,
                Map.of("getShooter", fake(Skeleton.class, Map.of()), "getFireTicks", 20)), minecart));
        assertNull(attackers.responsible(minecart));
    }

    @Test
    void anAnchorCountsForWhoeverUsedItThisVeryTick() {
        Location at = new Location(world, 10, 64, 10);
        Block anchor = fake(Block.class, Map.of("getBlockData", fake(RespawnAnchor.class, Map.of()),
                "getLocation", at));
        attackers.onUse(new PlayerInteractEvent(alex, Action.RIGHT_CLICK_BLOCK, null, anchor, BlockFace.UP));

        BlockState exploded = fake(BlockState.class, Map.of("getLocation", at));
        EntityDamageEvent damage = new EntityDamageByBlockEvent(null, exploded, villager(),
                DamageCause.BLOCK_EXPLOSION, fake(DamageSource.class, Map.of()), 5.0);
        assertSame(alex, attackers.responsible(damage));
        assertSame(alex, attackers.whoSetOff(new Location(world, 11, 64, 10)));
        assertNull(attackers.whoSetOff(new Location(world, 20, 64, 10)));
        tick++;
        assertNull(attackers.responsible(damage));
    }

    @Test
    void theFinalBlowDecidesWhoKilledSomeone() {
        EntityDamageEvent byCrystal = hit(withData(EnderCrystal.class), villager(), alex);
        assertSame(alex, attackers.killerOf(fake(Villager.class,
                Map.of("getLastDamageCause", byCrystal, "getKiller", steve))));
        EntityDamageEvent unknown = hit(withData(EnderCrystal.class), villager(), null);
        assertSame(steve, attackers.killerOf(fake(Villager.class,
                Map.of("getLastDamageCause", unknown, "getKiller", steve))));
        assertNull(attackers.killerOf(villager()));
    }

    @Test
    void blowingYourselfUpStillCountsForWhoeverWasAttackingYou() {
        Map<String, Object> answers = new HashMap<>(Map.of("getUniqueId", UUID.randomUUID(), "getKiller", steve));
        Player victim = fake(Player.class, answers);
        answers.put("getLastDamageCause", hit(withData(EnderCrystal.class), victim, victim));
        assertSame(steve, attackers.killerOf(victim));
    }

    /** A TNT block that can also be found through its world, as the location of lit TNT does. */
    private static Block tntBlock() {
        Map<String, Object> worldAnswers = new HashMap<>(Map.of("getUID", UUID.randomUUID()));
        World world = fake(World.class, worldAnswers);
        Block block = fake(Block.class, Map.of("getType", Material.TNT, "getWorld", world, "getX", 1, "getY", 64,
                "getZ", 1));
        worldAnswers.put("getBlockAt", block);
        return block;
    }

    private void place(Block block, Player by) {
        attackers.onPlaceTnt(new BlockPlaceEvent(block, fake(BlockState.class, Map.of()), block, null, by, true));
    }

    private TNTPrimed light(Block block, Player by) {
        Map<String, Object> answers = new HashMap<>();
        answers.put("getLocation", new Location(block.getWorld(), 1.5, 64, 1.5));
        answers.put("getSource", by);
        TNTPrimed tnt = withData(TNTPrimed.class, answers);
        attackers.onTntLit(new EntityAddToWorldEvent(tnt, block.getWorld()));
        return tnt;
    }

    @Test
    void tntCountsForWhoeverLitItOrElseForWhoeverPlacedIt() {
        Block block = tntBlock();
        place(block, alex);
        assertSame(steve, attackers.responsible(light(block, steve)));
        assertNull(attackers.responsible(light(block, null)), "each block placed is only lit once");

        place(block, alex);
        assertSame(alex, attackers.responsible(light(block, null)));

        place(block, alex);
        place(block, fake(Player.class, Map.of("getUniqueId", UUID.randomUUID(), "getGameMode", GameMode.CREATIVE)));
        assertNull(attackers.responsible(light(block, null)));
    }

}
