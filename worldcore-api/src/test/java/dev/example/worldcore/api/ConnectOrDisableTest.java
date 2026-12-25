package dev.example.worldcore.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

class ConnectOrDisableTest {

    private final List<String> logged = new ArrayList<>();
    private final List<Object> disabled = new ArrayList<>();
    private final Plugin plugin = FakePlugin.create(logged, disabled);

    @Test
    void aRefusalDisablesThePluginAndSaysWhy() {
        assertNull(WorldCore.connectOrDisable(plugin, () -> {
            throw new IllegalStateException("WorldCore is not running.");
        }));
        assertEquals(List.of("WorldCore is not running. Disabling Test."), logged);
        assertEquals(List.of(plugin), disabled);
    }

    @Test
    void returnsTheConnection() {
        assertEquals("link", WorldCore.connectOrDisable(plugin, () -> "link"));
        assertEquals(List.of(), logged);
        assertEquals(List.of(), disabled);
    }

    @Test
    void aBugIsNotMistakenForARefusal() {
        assertThrows(NullPointerException.class, () -> WorldCore.connectOrDisable(plugin, () -> {
            throw new NullPointerException("bug");
        }));
        assertEquals(List.of(), disabled);
    }
}
