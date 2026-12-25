package dev.example.worldcore.service;

import dev.example.worldcore.api.Economy;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.function.BiPredicate;
import java.util.function.Function;
import org.bukkit.entity.Player;
import org.bukkit.plugin.ServicesManager;

/**
 * The economy behind VaultUnlocked. Some economies, such as EssentialsX, offer only the older Vault API, so that
 * is used when there is no newer one.
 */
final class VaultEconomy implements Economy {

    private final BiPredicate<Player, BigDecimal> withdraw;
    private final BiPredicate<Player, BigDecimal> deposit;
    private final Function<BigDecimal, String> format;

    private VaultEconomy(BiPredicate<Player, BigDecimal> withdraw, BiPredicate<Player, BigDecimal> deposit,
                         Function<BigDecimal, String> format) {
        this.withdraw = withdraw;
        this.deposit = deposit;
        this.format = format;
    }

    /** @param plugin the name the economy sees as the one moving the money */
    static Optional<Economy> find(ServicesManager services, String plugin) {
        // By name, since the classes are missing without Vault, and the newer ones with the original Vault.
        if (isOffered(services, "net.milkbowl.vault2.economy.Economy")) {
            return modern(services, plugin);
        }
        return isOffered(services, "net.milkbowl.vault.economy.Economy") ? legacy(services) : Optional.empty();
    }

    private static boolean isOffered(ServicesManager services, String type) {
        return services.getKnownServices().stream().anyMatch(service -> service.getName().equals(type));
    }

    private static Optional<Economy> modern(ServicesManager services, String plugin) {
        return Optional.ofNullable(services.load(net.milkbowl.vault2.economy.Economy.class))
                .filter(economy -> economy.isEnabled())
                .map(economy -> new VaultEconomy(
                        (player, amount) -> economy.withdraw(plugin, player.getUniqueId(), amount).transactionSuccess(),
                        (player, amount) -> economy.deposit(plugin, player.getUniqueId(), amount).transactionSuccess(),
                        amount -> economy.format(plugin, amount)));
    }

    private static Optional<Economy> legacy(ServicesManager services) {
        return Optional.ofNullable(services.load(net.milkbowl.vault.economy.Economy.class))
                .filter(economy -> economy.isEnabled())
                .map(economy -> new VaultEconomy(
                        // Not every economy refuses to go below zero by itself.
                        (player, amount) -> economy.has(player, amount.doubleValue())
                                && economy.withdrawPlayer(player, amount.doubleValue()).transactionSuccess(),
                        (player, amount) -> economy.depositPlayer(player, amount.doubleValue()).transactionSuccess(),
                        amount -> economy.format(amount.doubleValue())));
    }

    @Override
    public boolean take(Player player, BigDecimal amount) {
        return withdraw.test(player, notNegative(amount));
    }

    @Override
    public boolean give(Player player, BigDecimal amount) {
        return deposit.test(player, notNegative(amount));
    }

    @Override
    public String format(BigDecimal amount) {
        return format.apply(amount);
    }

    private static BigDecimal notNegative(BigDecimal amount) {
        if (amount.signum() < 0) {
            throw new IllegalArgumentException("The amount is negative: " + amount);
        }
        return amount;
    }
}
