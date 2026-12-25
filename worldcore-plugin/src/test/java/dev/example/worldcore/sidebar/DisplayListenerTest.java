package dev.example.worldcore.sidebar;

import dev.example.worldcore.actionbar.ActionBarService;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import java.util.Locale;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DisplayListenerTest {

    @Test
    void quittingPlayerIsForgotten() {
        ActionBarService service = mock(ActionBarService.class);
        UUID id = UUID.randomUUID();
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(id);
        PlayerQuitEvent event = mock(PlayerQuitEvent.class);
        when(event.getPlayer()).thenReturn(player);

        new DisplayListener(service, mock(SidebarService.class)).onPlayerQuit(event);

        verify(service).forgetPlayer(id);
    }

    @Test
    void disabledPluginsNamespaceIsItsNameInLowerCase() {
        ActionBarService service = mock(ActionBarService.class);
        Plugin plugin = mock(Plugin.class);
        when(plugin.getName()).thenReturn("WorldCore");
        PluginDisableEvent event = mock(PluginDisableEvent.class);
        when(event.getPlugin()).thenReturn(plugin);

        new DisplayListener(service, mock(SidebarService.class)).onPluginDisable(event);

        verify(service).forgetNamespace("worldcore");
    }

    @Test
    void namespaceIgnoresTheDefaultLocale() {
        Locale previous = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("tr"));
        try {
            ActionBarService service = mock(ActionBarService.class);
            Plugin plugin = mock(Plugin.class);
            when(plugin.getName()).thenReturn("IRONGATE");
            PluginDisableEvent event = mock(PluginDisableEvent.class);
            when(event.getPlugin()).thenReturn(plugin);

            new DisplayListener(service, mock(SidebarService.class)).onPluginDisable(event);

            verify(service).forgetNamespace("irongate");
        } finally {
            Locale.setDefault(previous);
        }
    }
}
