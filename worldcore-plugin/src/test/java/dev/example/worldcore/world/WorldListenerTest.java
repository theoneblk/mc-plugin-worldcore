package dev.example.worldcore.world;

import dev.example.worldcore.service.WorldCoreService;
import dev.example.worldcore.storage.Snapshot;
import dev.example.worldcore.testsupport.TestServices;
import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.event.world.WorldLoadEvent;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WorldListenerTest {

    private static final long SEED = 5L;

    private static World world(UUID id, String name) {
        World world = mock(World.class);
        when(world.getUID()).thenReturn(id);
        when(world.getName()).thenReturn(name);
        when(world.getSeed()).thenReturn(SEED);
        when(world.getLoadedChunks()).thenReturn(new Chunk[0]);
        return world;
    }

    @Test
    void ignoredWorldIsNotRegistered() {
        WorldCoreService service = TestServices.service(new Snapshot(List.of(), List.of(), List.of(), List.of(), List.of(), Set.of()),
                TestServices.writer());
        UUID id = UUID.randomUUID();
        World nether = world(id, "nether");
        WorldListener listener = new WorldListener(service, new RegionScanner(service), Set.of("nether"));

        listener.onWorldLoad(new WorldLoadEvent(nether));

        assertFalse(service.partition(id).isPresent());
        verify(nether, never()).getLoadedChunks();
    }

    @Test
    void otherWorldsAreRegisteredAndTheirLoadedChunksScanned() {
        WorldCoreService service = TestServices.service(new Snapshot(List.of(), List.of(), List.of(), List.of(), List.of(), Set.of()),
                TestServices.writer());
        UUID id = UUID.randomUUID();
        World overworld = world(id, "overworld");
        WorldListener listener = new WorldListener(service, new RegionScanner(service), Set.of("nether"));

        listener.onWorldLoad(new WorldLoadEvent(overworld));

        assertTrue(service.partition(id).isPresent());
        verify(overworld).getLoadedChunks();
    }
}
