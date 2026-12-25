package dev.example.worldcore.world;

import dev.example.worldcore.api.ContainerOwner;
import dev.example.worldcore.api.Containers;
import java.util.Optional;
import java.util.UUID;
import org.bukkit.GameMode;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.loot.Lootable;
import org.bukkit.persistence.PersistentDataType;

/** Remembers the owner of a container on the container itself. */
public final class ContainerTracker implements Containers, Listener {

    /**
     * Reputation's key, from when it did this. Containers in chunks that are not loaded can't be given another
     * one, so changing this would lose their owners.
     */
    private static final NamespacedKey OWNER = new NamespacedKey("reputation", "container-owner");
    /** What is stored for {@link ContainerOwner#PLACE}. Also Reputation's. */
    private static final String PLACE = "settlement";

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        // Who builds in creative mode builds for the world, not for themselves.
        if (player.getGameMode() != GameMode.CREATIVE && player.getGameMode() != GameMode.SPECTATOR) {
            setOwner(event.getBlockPlaced(), ContainerOwner.player(player.getUniqueId()));
        }
    }

    /** Opening a generated chest fills it and forgets it was generated, so note that down just before. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onInteract(PlayerInteractEvent event) {
        Block block = event.getClickedBlock();
        if (block != null && event.getAction().isRightClick() && event.useInteractedBlock() != Event.Result.DENY
                && block.getState(false) instanceof Container container && hasUnopenedLoot(container)) {
            for (Block half : Containers.blocksOf(container.getInventory(), block)) {
                if (half.getState(false) instanceof Container part && hasUnopenedLoot(part)) {
                    store(part, ContainerOwner.PLACE); // live state; filling the chest right after saves it
                }
            }
        }
    }

    @Override
    public Optional<ContainerOwner> owner(Block block) {
        if (!(block.getState(false) instanceof Container container)) {
            return Optional.empty();
        }
        if (hasUnopenedLoot(container)) {
            return Optional.of(ContainerOwner.PLACE);
        }
        return Optional.ofNullable(container.getPersistentDataContainer().get(OWNER, PersistentDataType.STRING))
                .map(owner -> owner.equals(PLACE) ? ContainerOwner.PLACE
                        : ContainerOwner.player(UUID.fromString(owner)));
    }

    @Override
    public boolean setOwner(Block block, ContainerOwner owner) {
        if (!(block.getState() instanceof Container container)) {
            return false;
        }
        store(container, owner);
        return container.update(); // also makes sure the chunk gets saved
    }

    private static void store(Container container, ContainerOwner owner) {
        container.getPersistentDataContainer().set(OWNER, PersistentDataType.STRING,
                owner.player().map(UUID::toString).orElse(PLACE));
    }

    private static boolean hasUnopenedLoot(Container container) {
        return container instanceof Lootable lootable && lootable.getLootTable() != null;
    }
}
