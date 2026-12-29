package com.plugin.endervaults;

import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.metadata.FixedMetadataValue;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;

/** Sells vaults. */
final class PurchaseManager {

    enum Method { MONEY, COINS, ANY }

    static final String FIREWORK_TAG = "endervaults-firework";

    private final EnderVaults plugin;
    private final Set<UUID> busy = ConcurrentHashMap.newKeySet();

    PurchaseManager(EnderVaults plugin) {
        this.plugin = plugin;
    }

    /** @param after runs on the player's thread when the purchase has succeeded or failed */
    void buy(Player player, int vault, Method method, Runnable after) {
        if (!player.hasPermission("endervaults.buy")) {
            plugin.send(player, "no-permission");
        } else if (vault < 1 || vault > plugin.settings().maxVaults) {
            plugin.send(player, "invalid-vault");
        } else if (busy.add(player.getUniqueId())) { // one purchase at a time, so nobody is charged twice
            Runnable done = () -> busy.remove(player.getUniqueId());
            plugin.vaults().withData(player, data -> {
                CompletableFuture<Boolean> sale;
                try {
                    sale = sell(player, data, vault, method);
                } catch (RuntimeException e) { // from an economy plugin
                    done.run();
                    throw e;
                }
                sale.whenComplete((sold, error) -> done.run());
                Tasks.then(plugin, player, sale, (sold, error) -> {
                    if (error != null) plugin.send(player, "load-failed");
                    else if (sold) celebrate(player);
                    after.run();
                }, sold -> {});
            }, done);
        }
    }

    private CompletableFuture<Boolean> sell(Player player, PlayerData data, int vault, Method method) {
        Settings settings = plugin.settings();
        int unlocked = plugin.vaults().unlocked(player, data);
        if (vault <= unlocked) return refuse(player, "already-unlocked", "vault", vault);
        if (vault > unlocked + 1) return refuse(player, "unlock-in-order", "next", unlocked + 1);
        if (!settings.isForSale(vault)) return refuse(player, "not-for-sale", "vault", vault);

        double money = settings.moneyCost(vault);
        int coins = settings.coinsCost(vault);
        Currencies currencies = plugin.currencies();
        if (money <= 0 && coins <= 0) {
            return unlock(player, data, vault, () -> {}, "purchase-success-free", "");
        }
        if (money > 0 && method != Method.COINS && currencies.takeMoney(player, money)) {
            return unlock(player, data, vault, () -> currencies.giveMoney(player, money), "purchase-success-money", currencies.formatMoney(money));
        }
        if (coins > 0 && method != Method.MONEY) {
            if (settings.useCustomCoins) {
                return plugin.store().buyWithCoins(data, vault, coins).thenApply(bought -> {
                    if (bought) plugin.send(player, "purchase-success-coins", "vault", vault, "cost", coins);
                    else plugin.send(player, "insufficient-funds");
                    return bought;
                });
            }
            if (currencies.takePoints(player, coins)) {
                return unlock(player, data, vault, () -> currencies.givePoints(player, coins), "purchase-success-coins", coins);
            }
        }
        if (settings.sounds) Compat.playDeny(player);
        return refuse(player, "insufficient-funds");
    }

    private CompletableFuture<Boolean> refuse(Player player, String message, Object... replacements) {
        plugin.send(player, message, replacements);
        return CompletableFuture.completedFuture(false);
    }

    /** The price has been paid at this point. Does not depend on the player staying online. */
    private CompletableFuture<Boolean> unlock(Player player, PlayerData data, int vault, Runnable refund, String receipt, Object cost) {
        return plugin.store().raiseUnlocked(data, vault).handle((done, error) -> {
            if (error == null) {
                plugin.send(player, receipt, "vault", vault, "cost", cost);
                return true;
            }
            plugin.getLogger().warning("Vault " + vault + " could not be unlocked for " + player.getName() + "; refunding the price.");
            Tasks.global(plugin, refund);
            throw new CompletionException(error);
        });
    }

    private void celebrate(Player player) {
        if (plugin.settings().sounds) Compat.playUnlock(player);
        if (!plugin.settings().fireworks) return;
        Firework firework = player.getWorld().spawn(player.getLocation(), Firework.class);
        firework.setMetadata(FIREWORK_TAG, new FixedMetadataValue(plugin, true));
        FireworkMeta meta = firework.getFireworkMeta();
        meta.addEffect(FireworkEffect.builder().withColor(Color.PURPLE, Color.TEAL).withFade(Color.BLACK)
                .with(FireworkEffect.Type.BALL).trail(true).build());
        meta.setPower(0);
        firework.setFireworkMeta(meta);
    }
}
