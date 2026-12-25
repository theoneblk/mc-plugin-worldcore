package dev.example.worldcore.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import dev.example.worldcore.api.Namespace;
import dev.example.worldcore.service.WorldCoreService;
import dev.example.worldcore.storage.H2Storage;
import dev.example.worldcore.storage.WriteBehind;
import dev.example.worldcore.testsupport.TestServices;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.Chunk;
import org.bukkit.ExplosionResult;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PlacedBlockListenerTest {

    @TempDir
    Path dir;

    private final UUID id = UUID.randomUUID();
    private final World world = mock(World.class);
    private final Map<Integer, Block> blocks = new HashMap<>();
    private final List<Runnable> nextTick = new ArrayList<>();
    private final Plugin plugin = mock(Plugin.class);
    private WriteBehind writer;
    private WorldCoreService core;
    private PlacedBlockListener listener;

    @BeforeEach
    void setUp() throws Exception {
        when(world.getUID()).thenReturn(id);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(call -> block(call.getArgument(0)));
        when(plugin.getName()).thenReturn("Trees");
        start();
    }

    @AfterEach
    void stop() {
        assertEquals(List.of(), writer.close(Duration.ofSeconds(5)));
    }

    private void start() throws Exception {
        H2Storage storage = new H2Storage(dir.resolve("worldcore"));
        var snapshot = storage.loadAll();
        writer = new WriteBehind(storage, Logger.getLogger("test"), System::currentTimeMillis);
        core = TestServices.service(snapshot, writer);
        listener = new PlacedBlockListener(core.placedBlocks(), nextTick::add);
        Namespace namespace = core.claim(plugin);
        namespace.rememberPlaced(block -> block.getType() == Material.OAK_LOG);
    }

    /** Blocks along x, all at y -5 and z 3. */
    private Block block(int x) {
        Block known = blocks.get(x);
        if (known != null) {
            return known;
        }
        Block block = mock(Block.class);
        blocks.put(x, block);
        when(block.getWorld()).thenReturn(world);
        when(block.getX()).thenReturn(x);
        when(block.getY()).thenReturn(-5);
        when(block.getZ()).thenReturn(3);
        when(block.getType()).thenReturn(Material.OAK_LOG);
        when(block.getRelative(any(BlockFace.class))).thenAnswer(call -> block(x + call.<BlockFace>getArgument(0).getModX()));
        return block;
    }

    private boolean placed(int x) {
        return core.placedBlocks().isPlaced(block(x));
    }

    private void place(int x) {
        BlockPlaceEvent event = mock(BlockPlaceEvent.class);
        Block block = block(x);
        when(event.getBlockPlaced()).thenReturn(block);
        listener.onPlace(event);
    }

    private void breakBlock(int x) {
        BlockBreakEvent event = mock(BlockBreakEvent.class);
        Block block = block(x);
        when(event.getBlock()).thenReturn(block);
        listener.onBreak(event);
    }

    private void explode(ExplosionResult result, int x) {
        BlockExplodeEvent event = mock(BlockExplodeEvent.class);
        List<Block> hit = List.of(block(x));
        when(event.getExplosionResult()).thenReturn(result);
        when(event.blockList()).thenReturn(hit);
        listener.onBlockExplode(event);
    }

    private void tick() {
        List<Runnable> due = List.copyOf(nextTick);
        nextTick.clear();
        due.forEach(Runnable::run);
    }

    @Test
    void laterListenersOfABreakStillSeeThatTheBlockWasPlaced() {
        place(1);
        breakBlock(1);
        assertTrue(placed(1));
        tick();
        assertFalse(placed(1));
    }

    @Test
    void fireTakesThemToo() {
        place(1);
        BlockBurnEvent event = mock(BlockBurnEvent.class);
        Block burning = block(1);
        when(event.getBlock()).thenReturn(burning);
        listener.onBurn(event);
        assertTrue(placed(1));
        tick();
        assertFalse(placed(1));
    }

    @Test
    void aBlockPlacedAgainInTheSameTickIsKept() {
        place(1);
        breakBlock(1);
        place(1);
        tick();
        assertTrue(placed(1));
    }

    @Test
    void onlyBlocksThatPluginsAskForAreRemembered() {
        Block stone = block(1);
        place(1);
        when(stone.getType()).thenReturn(Material.STONE);
        place(1); // takes the place of the log
        assertFalse(placed(1));

        core.pluginDisabled(plugin);
        place(2);
        assertFalse(placed(2));
    }

    @Test
    void pistonsMoveNeighboursTogether() {
        place(15);
        place(16); // the next chunk
        BlockPistonExtendEvent event = mock(BlockPistonExtendEvent.class);
        List<Block> pushed = List.of(block(15), block(16), block(17));
        when(event.getBlocks()).thenReturn(pushed);
        when(event.getDirection()).thenReturn(BlockFace.EAST);
        listener.onExtend(event);

        assertFalse(placed(15));
        assertTrue(placed(16) && placed(17));
        assertFalse(placed(18), "17 was natural");
        Chunk chunk = mock(Chunk.class);
        when(chunk.getWorld()).thenReturn(world);
        assertEquals(Set.of(), core.placedBlocks().in(chunk));
        when(chunk.getX()).thenReturn(1);
        assertEquals(Set.of(block(16), block(17)), core.placedBlocks().in(chunk));
    }

    @Test
    void explosionsThatLeaveBlocksAloneForgetNothing() {
        place(1);
        explode(ExplosionResult.KEEP, 1);
        tick();
        assertTrue(placed(1));
        explode(ExplosionResult.DESTROY, 1);
        tick();
        assertFalse(placed(1));
    }

    @Test
    void theBlocksSurviveARestart() throws Exception {
        place(1);
        place(-20);
        place(7);
        breakBlock(1);
        tick();
        stop();
        start();
        assertFalse(placed(1));
        assertTrue(placed(-20) && placed(7));
        breakBlock(-20);
        tick();
        stop();
        start();
        assertFalse(placed(-20));
        assertTrue(placed(7));
    }
}
