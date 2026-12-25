package dev.example.worldcore.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import dev.example.worldcore.api.Economy;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import net.milkbowl.vault2.economy.EconomyResponse;
import net.milkbowl.vault2.economy.EconomyResponse.ResponseType;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.ServicesManager;
import org.junit.jupiter.api.Test;

class VaultEconomyTest {

    private static final BigDecimal PRICE = BigDecimal.valueOf(200);

    private final ServicesManager services = mock(ServicesManager.class);
    private final Player player = mock(Player.class);

    private <T> void offer(Class<T> type, T service) {
        when(services.getKnownServices()).thenReturn(List.of(type));
        when(services.load(type)).thenReturn(service);
    }

    @Test
    void theEconomySeesWhichPluginMovesTheMoney() {
        UUID id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        var vault = mock(net.milkbowl.vault2.economy.Economy.class);
        when(vault.isEnabled()).thenReturn(true);
        when(vault.withdraw("Shop", id, PRICE)).thenReturn(new EconomyResponse(PRICE, PRICE, ResponseType.SUCCESS, ""));
        when(vault.deposit("Shop", id, PRICE)).thenReturn(new EconomyResponse(PRICE, PRICE, ResponseType.FAILURE, ""));
        when(vault.format("Shop", PRICE)).thenReturn("$200");
        offer(net.milkbowl.vault2.economy.Economy.class, vault);

        Economy economy = VaultEconomy.find(services, "Shop").orElseThrow();
        assertTrue(economy.take(player, PRICE));
        assertFalse(economy.give(player, PRICE));
        assertEquals("$200", economy.format(PRICE));
        assertThrows(IllegalArgumentException.class, () -> economy.take(player, PRICE.negate()));
        assertThrows(IllegalArgumentException.class, () -> economy.give(player, PRICE.negate()));

        when(vault.isEnabled()).thenReturn(false);
        assertTrue(VaultEconomy.find(services, "Shop").isEmpty());
    }

    @Test
    void economiesWithOnlyTheOlderApiWork() {
        var older = mock(net.milkbowl.vault.economy.Economy.class);
        var success = new net.milkbowl.vault.economy.EconomyResponse(200, 0,
                net.milkbowl.vault.economy.EconomyResponse.ResponseType.SUCCESS, "");
        when(older.isEnabled()).thenReturn(true);
        when(older.withdrawPlayer(any(OfflinePlayer.class), anyDouble())).thenReturn(success);
        when(older.depositPlayer(player, 200.0)).thenReturn(success);
        when(older.has(player, 200.0)).thenReturn(true);
        offer(net.milkbowl.vault.economy.Economy.class, older);

        Economy economy = VaultEconomy.find(services, "Shop").orElseThrow();
        assertTrue(economy.take(player, PRICE));
        assertFalse(economy.take(player, BigDecimal.valueOf(201)));
        assertTrue(economy.give(player, PRICE));
    }

    @Test
    void aServerNeedsNoEconomy() {
        when(services.getKnownServices()).thenReturn(List.of());
        assertTrue(VaultEconomy.find(services, "Shop").isEmpty());
    }
}
