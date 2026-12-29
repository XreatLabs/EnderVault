package com.plugin.endervaults;

import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.metadata.FixedMetadataValue;

/** Sells vaults. */
final class PurchaseManager {

    enum Method { MONEY, COINS, ANY }

    static final String FIREWORK_TAG = "endervaults-firework";

    private final EnderVaults plugin;

    PurchaseManager(EnderVaults plugin) {
        this.plugin = plugin;
    }

    void buy(Player player, int vault, Method method) {
        if (!player.hasPermission("endervaults.buy")) {
            plugin.send(player, "no-permission");
            return;
        }
        if (vault < 1 || vault > plugin.settings().maxVaults) {
            plugin.send(player, "invalid-vault");
            return;
        }
        plugin.vaults().withData(player, data -> buy(player, data, vault, method));
    }

    private void buy(Player player, PlayerData data, int vault, Method method) {
        Settings settings = plugin.settings();
        String receipt;
        Object cost = "";
        // Holding the lock from check to unlock means nobody can be charged twice.
        synchronized (data) {
            int unlocked = plugin.vaults().unlocked(player, data);
            if (vault <= unlocked) {
                plugin.send(player, "already-unlocked", "vault", vault);
                return;
            }
            if (vault > unlocked + 1) {
                plugin.send(player, "unlock-in-order", "next", unlocked + 1);
                return;
            }
            if (!settings.isForSale(vault)) {
                plugin.send(player, "not-for-sale", "vault", vault);
                return;
            }
            double money = settings.moneyCost(vault);
            int coins = settings.coinsCost(vault);
            if (money <= 0 && coins <= 0) {
                receipt = "purchase-success-free";
            } else if (money > 0 && method != Method.COINS && plugin.currencies().takeMoney(player, money)) {
                receipt = "purchase-success-money";
                cost = plugin.currencies().formatMoney(money);
            } else if (coins > 0 && method != Method.MONEY && plugin.currencies().takeCoins(player, data, coins)) {
                receipt = "purchase-success-coins";
                cost = coins;
            } else {
                plugin.send(player, "insufficient-funds");
                if (settings.sounds) Compat.playDeny(player);
                return;
            }
            data.setUnlocked(vault);
        }
        plugin.store().save(data);
        plugin.send(player, receipt, "vault", vault, "cost", cost);
        if (settings.sounds) Compat.playUnlock(player);
        if (settings.fireworks) celebrate(player);
    }

    private void celebrate(Player player) {
        Firework firework = player.getWorld().spawn(player.getLocation(), Firework.class);
        firework.setMetadata(FIREWORK_TAG, new FixedMetadataValue(plugin, true));
        FireworkMeta meta = firework.getFireworkMeta();
        meta.addEffect(FireworkEffect.builder().withColor(Color.PURPLE, Color.TEAL).withFade(Color.BLACK)
                .with(FireworkEffect.Type.BALL).trail(true).build());
        meta.setPower(0);
        firework.setFireworkMeta(meta);
    }
}
