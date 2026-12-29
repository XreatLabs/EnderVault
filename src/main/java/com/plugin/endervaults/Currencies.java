package com.plugin.endervaults;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.logging.Level;

/** What vaults are paid with. Every method fails closed: no provider means no sale. */
final class Currencies {

    private final EnderVaults plugin;

    Currencies(EnderVaults plugin) {
        this.plugin = plugin;
    }

    private boolean viaVault() {
        // Vault disables itself on servers it does not support, so being installed is not enough.
        return plugin.settings().useVault && Bukkit.getPluginManager().isPluginEnabled("Vault") && VaultHook.isAvailable();
    }

    boolean takeMoney(Player player, double amount) {
        return viaVault() && VaultHook.take(player, amount);
    }

    String formatMoney(double amount) {
        return viaVault() ? VaultHook.format(amount) : "$" + String.format(Locale.US, "%,.2f", amount);
    }

    void giveMoney(Player player, double amount) {
        if (!viaVault() || !VaultHook.give(player, amount)) logFailedRefund(player, formatMoney(amount));
    }

    boolean takePoints(Player player, int amount) {
        return plugin.settings().usePlayerPoints
                && Boolean.TRUE.equals(playerPoints("take", new Class<?>[]{UUID.class, int.class}, player.getUniqueId(), amount));
    }

    void givePoints(Player player, int amount) {
        if (!Boolean.TRUE.equals(playerPoints("give", new Class<?>[]{UUID.class, int.class}, player.getUniqueId(), amount))) {
            logFailedRefund(player, amount + " points");
        }
    }

    private void logFailedRefund(Player player, String amount) {
        plugin.getLogger().severe("Could not refund " + amount + " to " + player.getName() + ". Please do it manually.");
    }

    /** Balance lines for the menu. */
    List<String> describe(Player player, PlayerData data) {
        List<String> lines = new ArrayList<>();
        if (viaVault()) {
            lines.add("&7Money: &6" + VaultHook.format(VaultHook.balance(player)));
        }
        if (plugin.settings().useCustomCoins) {
            lines.add("&7Coins: &e" + data.getCoins());
        } else if (plugin.settings().usePlayerPoints) {
            Object points = playerPoints("look", new Class<?>[]{UUID.class}, player.getUniqueId());
            if (points != null) lines.add("&7Coins: &e" + points);
        }
        return lines;
    }

    /** PlayerPoints is not in a public repository we can rely on, and these methods never changed. */
    private Object playerPoints(String method, Class<?>[] types, Object... args) {
        Plugin points = Bukkit.getPluginManager().getPlugin("PlayerPoints");
        if (points == null || !points.isEnabled()) return null;
        try {
            Object api = points.getClass().getMethod("getAPI").invoke(points);
            Method target = api.getClass().getMethod(method, types);
            return target.invoke(api, args);
        } catch (ReflectiveOperationException e) {
            plugin.getLogger().log(Level.WARNING, "PlayerPoints call failed", e);
            return null;
        }
    }
}
