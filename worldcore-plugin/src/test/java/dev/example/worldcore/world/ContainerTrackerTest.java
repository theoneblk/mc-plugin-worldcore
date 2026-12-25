package dev.example.worldcore.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import dev.example.worldcore.api.ContainerOwner;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.bukkit.GameMode;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Chest;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.loot.LootTable;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.Test;

class ContainerTrackerTest {

    /** As Reputation stored it: existing chests must keep their owners. */
    private static final NamespacedKey STORED = new NamespacedKey("reputation", "container-owner");

    private final ContainerTracker tracker = new ContainerTracker();
    private final UUID steve = UUID.randomUUID();
    private final Map<NamespacedKey, String> data = new HashMap<>();
    private final Chest state = mock(Chest.class);
    private final Block chest = chest();

    private Block chest() {
        PersistentDataContainer container = mock(PersistentDataContainer.class);
        when(container.get(any(), any())).thenAnswer(call -> data.get(call.<NamespacedKey>getArgument(0)));
        doAnswer(call -> data.put(call.getArgument(0), call.getArgument(2)))
                .when(container).set(any(), any(PersistentDataType.class), any());
        when(state.getPersistentDataContainer()).thenReturn(container);
        when(state.update()).thenReturn(true);
        Inventory inventory = mock(Inventory.class);
        when(state.getInventory()).thenReturn(inventory);
        Block block = mock(Block.class);
        when(block.getState(false)).thenReturn(state);
        when(block.getState()).thenReturn(state);
        return block;
    }

    private void place(GameMode mode) {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(steve);
        when(player.getGameMode()).thenReturn(mode);
        BlockPlaceEvent event = mock(BlockPlaceEvent.class);
        when(event.getPlayer()).thenReturn(player);
        when(event.getBlockPlaced()).thenReturn(chest);
        tracker.onPlace(event);
    }

    @Test
    void ownersStoredByReputationAreKept() {
        assertEquals(Optional.empty(), tracker.owner(chest));
        data.put(STORED, steve.toString());
        assertEquals(Optional.of(ContainerOwner.player(steve)), tracker.owner(chest));
        data.put(STORED, "settlement");
        assertEquals(Optional.of(ContainerOwner.PLACE), tracker.owner(chest));
    }

    @Test
    void playersOwnWhatTheyPlaceButNotInCreativeMode() {
        place(GameMode.CREATIVE);
        assertEquals(Optional.empty(), tracker.owner(chest));
        place(GameMode.SURVIVAL);
        assertEquals(Map.of(STORED, steve.toString()), data);
        tracker.setOwner(chest, ContainerOwner.PLACE);
        assertEquals(Map.of(STORED, "settlement"), data);
    }

    @Test
    void aGeneratedChestStillBelongsToThePlaceOnceItsLootIsTaken() {
        when(state.getLootTable()).thenReturn(mock(LootTable.class));
        assertEquals(Optional.of(ContainerOwner.PLACE), tracker.owner(chest));

        PlayerInteractEvent event = mock(PlayerInteractEvent.class);
        when(event.getClickedBlock()).thenReturn(chest);
        when(event.getAction()).thenReturn(Action.RIGHT_CLICK_BLOCK);
        when(event.useInteractedBlock()).thenReturn(Event.Result.ALLOW);
        tracker.onInteract(event);
        when(state.getLootTable()).thenReturn(null);
        assertEquals(Optional.of(ContainerOwner.PLACE), tracker.owner(chest));
    }

    @Test
    void otherBlocksHaveNoOwner() {
        Block stone = mock(Block.class);
        BlockState plain = mock(BlockState.class);
        when(stone.getState()).thenReturn(plain);
        when(stone.getState(false)).thenReturn(plain);
        assertFalse(tracker.setOwner(stone, ContainerOwner.PLACE));
        assertEquals(Optional.empty(), tracker.owner(stone));
    }
}
