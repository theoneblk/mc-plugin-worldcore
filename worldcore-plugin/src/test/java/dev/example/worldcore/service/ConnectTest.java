package dev.example.worldcore.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import dev.example.worldcore.api.ApiVersion;
import dev.example.worldcore.api.WorldCore;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

/** The check every plugin makes before it uses WorldCore. */
class ConnectTest {

    private final Plugin plugin = mock(Plugin.class, RETURNS_DEEP_STUBS);

    private void install(WorldCore service) {
        when(plugin.getServer().getServicesManager().load(WorldCore.class)).thenReturn(service);
    }

    @Test
    void returnsTheRunningService() {
        WorldCore service = mock(WorldCore.class);
        when(service.apiVersion()).thenReturn(ApiVersion.CURRENT);
        install(service);
        assertSame(service, WorldCore.connect(plugin, ApiVersion.CURRENT));
    }

    @Test
    void refusesWhenWorldCoreDidNotStart() {
        install(null);
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> WorldCore.connect(plugin, ApiVersion.CURRENT));
        assertEquals("WorldCore is not running; see its startup error above.", e.getMessage());
    }

    @Test
    void comparesTheInstalledVersionWithTheOneThePluginWasBuiltAgainst() {
        WorldCore service = mock(WorldCore.class);
        when(service.apiVersion()).thenReturn("0.4.0");
        install(service);
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> WorldCore.connect(plugin, "0.3.0"));
        assertEquals("WorldCore API 0.4.0 is not compatible with the 0.3.0 this plugin was built against.",
                e.getMessage());
    }
}
