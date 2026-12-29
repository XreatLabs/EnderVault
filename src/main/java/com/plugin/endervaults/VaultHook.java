package com.plugin.endervaults;

import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.RegisteredServiceProvider;

/** The only class that touches the Vault API. Call it only when Vault is installed. */
final class VaultHook {

    private VaultHook() {}

    /** Looked up on every use, because economies may register or change at any time. May be null. */
    private static Economy economy() {
        RegisteredServiceProvider<Economy> service = Bukkit.getServicesManager().getRegistration(Economy.class);
        return service == null ? null : service.getProvider();
    }

    static boolean isAvailable() {
        return economy() != null;
    }

    static boolean take(Player player, double amount) {
        Economy economy = economy();
        return economy != null && economy.has(player, amount) && economy.withdrawPlayer(player, amount).transactionSuccess();
    }

    static boolean give(Player player, double amount) {
        Economy economy = economy();
        return economy != null && economy.depositPlayer(player, amount).transactionSuccess();
    }

    static String format(double amount) {
        return economy().format(amount);
    }

    static double balance(Player player) {
        return economy().getBalance(player);
    }
}
