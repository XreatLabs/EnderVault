package com.plugin.endervaults;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.logging.Level;

/** Opens vaults and writes their contents back. */
final class VaultManager {

    private final EnderVaults plugin;
    /** Exactly one live inventory per vault, otherwise two viewers could duplicate items. */
    private final Map<String, VaultHolder> open = new ConcurrentHashMap<>();

    /** Vaults waiting for the storage. */
    private final Set<String> opening = ConcurrentHashMap.newKeySet();

    VaultManager(EnderVaults plugin) {
        this.plugin = plugin;
    }

    /** Vaults a player may use: bought ones, or more if their rank grants them. */
    int unlocked(Player player, PlayerData data) {
        int max = plugin.settings().maxVaults;
        int unlocked = Math.min(max, data.getUnlocked());
        for (int n = max; n > unlocked; n--) {
            if (player.hasPermission("endervaults.vaults." + n)) return n;
        }
        return unlocked;
    }

    /** Rows in this player's vaults: the configured size, or more if their rank grants it. */
    int rows(Player player) {
        int rows = plugin.settings().vaultRows;
        for (int n = 6; n > rows; n--) {
            if (player.hasPermission("endervaults.rows." + n)) return n;
        }
        return rows;
    }

    /** Runs the action on the player's thread with up-to-date data. */
    void withData(Player player, Consumer<PlayerData> action) {
        withData(player, action, () -> {});
    }

    void withData(Player player, Consumer<PlayerData> action, Runnable failed) {
        Tasks.then(plugin, player, plugin.store().load(player.getUniqueId()), (data, error) -> {
            if (error == null) {
                action.accept(data);
            } else {
                failed.run();
                plugin.send(player, "load-failed");
            }
        }, data -> failed.run());
    }

    void openOwn(Player player, int vault) {
        Settings settings = plugin.settings();
        if (vault < 1 || vault > settings.maxVaults) {
            plugin.send(player, "invalid-vault");
        } else if (settings.disabledWorlds.contains(player.getWorld().getName())) {
            plugin.send(player, "disabled-world");
        } else if (!player.hasPermission("endervaults.open." + vault)) {
            plugin.send(player, "no-permission");
        } else {
            withData(player, data -> {
                int unlocked = unlocked(player, data);
                if (vault <= unlocked) {
                    show(player, data, vault);
                } else if (vault == unlocked + 1 && settings.purchasePrompt && settings.isForSale(vault)
                        && player.hasPermission("endervaults.buy")) {
                    plugin.menus().openConfirm(player, vault);
                } else {
                    plugin.send(player, "not-unlocked", "vault", vault);
                    if (settings.sounds) Compat.playDeny(player);
                }
            });
        }
    }

    void openOther(Player admin, UUID owner, int vault) {
        if (vault == 1 && plugin.settings().vanillaFirstVault) {
            Player target = Bukkit.getPlayer(owner);
            if (target == null) {
                plugin.send(admin, "owner-offline");
            } else if (Tasks.FOLIA && target != admin) {
                // The two players can be on different threads, and the inventory is not thread-safe.
                plugin.send(admin, "folia-enderchest");
            } else {
                admin.openInventory(target.getEnderChest());
            }
            return;
        }
        Tasks.then(plugin, admin, plugin.store().load(owner), (data, error) -> {
            if (error != null) plugin.send(admin, "load-failed");
            else show(admin, data, vault);
        }, data -> {});
    }

    private void show(Player viewer, PlayerData data, int vault) {
        if (viewer.getUniqueId().equals(data.owner) && vault == 1 && plugin.settings().vanillaFirstVault) {
            viewer.openInventory(viewer.getEnderChest());
            opened(viewer, data, vault);
            return;
        }
        // Close first: if this same vault is already on screen, that saves and releases it.
        viewer.closeInventory();
        String key = key(data.owner, vault);
        synchronized (open) {
            VaultHolder holder = open.get(key);
            // On Folia two viewers may live on different threads.
            if (opening.contains(key) || (holder != null && Tasks.FOLIA)) {
                plugin.send(viewer, "vault-busy");
                return;
            }
            if (holder != null) {
                if (present(viewer, holder)) opened(viewer, data, vault);
                return;
            }
            opening.add(key);
        }
        Tasks.then(plugin, viewer, plugin.store().beginEdit(data, vault), (reserved, error) -> {
            try {
                if (error != null) plugin.send(viewer, "load-failed");
                else if (!reserved) plugin.send(viewer, "vault-busy");
                else begin(viewer, data, vault);
            } finally {
                opening.remove(key);
            }
        }, reserved -> {
            if (Boolean.TRUE.equals(reserved)) plugin.store().endEdit(data, vault);
            opening.remove(key);
        });
    }

    private void begin(Player viewer, PlayerData data, int vault) {
        boolean own = viewer.getUniqueId().equals(data.owner);
        VaultHolder holder;
        try {
            viewer.closeInventory(); // they may have opened something while we were waiting
            // Others always see all six rows, so nothing the owner has stored is hidden from them.
            holder = create(viewer, data, vault, own ? rows(viewer) * 9 : 54);
        } catch (RuntimeException | Error e) {
            plugin.store().endEdit(data, vault);
            throw e;
        }
        open.put(key(data.owner, vault), holder);
        if (own && vault == 1) moveVanillaItems(viewer, holder);
        if (present(viewer, holder)) opened(viewer, data, vault);
    }

    private boolean present(Player viewer, VaultHolder holder) {
        viewer.openInventory(holder.inventory);
        if (holder.inventory.getViewers().contains(viewer)) return true;
        release(holder, null); // another plugin cancelled it
        return false;
    }

    private void opened(Player viewer, PlayerData data, int vault) {
        if (viewer.getUniqueId().equals(data.owner)) plugin.send(viewer, "vault-opened", "vault", vault);
        if (plugin.settings().sounds) Compat.playOpen(viewer);
    }

    /** When vault 1 replaces the vanilla ender chest, brings along what is still in there. */
    private void moveVanillaItems(Player player, VaultHolder holder) {
        Inventory vanilla = player.getEnderChest();
        boolean moved = false;
        for (int slot = 0; slot < vanilla.getSize(); slot++) {
            ItemStack item = vanilla.getItem(slot);
            if (item == null || item.getType() == Material.AIR) continue;
            int target = holder.inventory.getItem(slot % holder.inventory.getSize()) == null && slot < holder.inventory.getSize()
                    ? slot : holder.inventory.firstEmpty();
            if (target < 0) break; // the rest follows when there is room
            holder.inventory.setItem(target, item);
            vanilla.setItem(slot, null);
            moved = true;
        }
        if (!moved) return;
        save(holder, player);
        player.saveData(); // so that a crash cannot bring the originals back
    }

    private VaultHolder create(Player viewer, PlayerData data, int vault, int size) {
        VaultHolder holder = new VaultHolder(data, vault);
        Inventory inventory = Bukkit.createInventory(holder, size, Compat.title(plugin.title(viewer, "gui.vault-title", "vault", vault)));
        holder.inventory = inventory;

        List<StoredItem> homeless = new ArrayList<>();
        for (StoredItem stored : data.getVault(vault)) {
            if (stored.slot < 0 || stored.slot >= size || inventory.getItem(stored.slot) != null) {
                homeless.add(stored);
                continue;
            }
            ItemStack item = decode(data, vault, stored);
            if (item == null) holder.withheld.add(stored);
            else inventory.setItem(stored.slot, item);
        }
        for (StoredItem stored : homeless) {
            int slot = inventory.firstEmpty();
            ItemStack item = slot < 0 ? null : decode(data, vault, stored);
            if (item == null) holder.withheld.add(stored);
            else inventory.setItem(slot, item);
        }
        return holder;
    }

    private ItemStack decode(PlayerData data, int vault, StoredItem stored) {
        try {
            ItemStack item = ItemCodec.decode(stored.data);
            if (item != null && item.getType() != Material.AIR) return item;
            plugin.getLogger().warning("Unknown item in vault " + vault + " of " + data.owner + "; it stays in the file.");
        } catch (Exception | LinkageError e) {
            plugin.getLogger().log(Level.WARNING, "Unreadable item in vault " + vault + " of " + data.owner
                    + "; it stays in the file.", e);
        }
        return null;
    }

    /** Must run on the thread that owns the viewers. */
    private void save(VaultHolder holder, HumanEntity viewer) {
        List<StoredItem> items = new ArrayList<>();
        ItemStack[] contents = holder.inventory.getContents();
        for (int slot = 0; slot < contents.length; slot++) {
            ItemStack item = contents[slot];
            if (item == null || item.getType() == Material.AIR) continue;
            try {
                items.add(new StoredItem(slot, ItemCodec.encode(item)));
            } catch (Exception | LinkageError e) {
                plugin.getLogger().log(Level.SEVERE, "Could not store " + item.getType() + " in vault " + holder.vault
                        + " of " + holder.data.owner, e);
                if (viewer instanceof Player) {
                    holder.inventory.setItem(slot, null);
                    viewer.getWorld().dropItem(viewer.getLocation(), item);
                    plugin.send(viewer, "item-returned");
                }
            }
        }
        items.addAll(holder.withheld);
        if (holder.data.setVault(holder.vault, items)) plugin.store().saveVault(holder.data, holder.vault);
    }

    void closed(VaultHolder holder, HumanEntity viewer) {
        save(holder, viewer);
        release(holder, viewer);
    }

    private void release(VaultHolder holder, HumanEntity leaving) {
        synchronized (open) {
            for (HumanEntity other : holder.inventory.getViewers()) {
                if (other != leaving && !other.equals(leaving)) return;
            }
            if (open.remove(key(holder.data.owner, holder.vault), holder)) plugin.store().endEdit(holder.data, holder.vault);
        }
    }

    /** Closes vaults whose reservation is about to run out because the database is unreachable. */
    void closeUnsafe() {
        for (VaultHolder holder : open.values()) {
            if (plugin.store().mayEdit(holder.data, holder.vault)) continue;
            for (HumanEntity viewer : new ArrayList<>(holder.inventory.getViewers())) {
                if (!(viewer instanceof Player)) continue;
                Tasks.run(plugin, (Player) viewer, () -> {
                    if (!holder.inventory.getViewers().contains(viewer)) return;
                    viewer.closeInventory();
                    plugin.send(viewer, "connection-lost");
                });
            }
        }
    }

    void autosave() {
        for (VaultHolder holder : open.values()) {
            for (HumanEntity viewer : new ArrayList<>(holder.inventory.getViewers())) {
                if (!(viewer instanceof Player)) continue;
                Tasks.run(plugin, (Player) viewer, () -> {
                    if (open.containsValue(holder)) save(holder, viewer);
                });
                break;
            }
        }
    }

    void saveAndCloseAll() {
        for (VaultHolder holder : new ArrayList<>(open.values())) {
            try {
                save(holder, null);
                for (HumanEntity viewer : new ArrayList<>(holder.inventory.getViewers())) viewer.closeInventory();
                plugin.store().endEdit(holder.data, holder.vault);
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.SEVERE, "Error while closing a vault of " + holder.data.owner, e);
            }
        }
        open.clear();
    }

    boolean hasOpenVault(UUID owner) {
        for (VaultHolder holder : open.values()) {
            if (holder.data.owner.equals(owner)) return true;
        }
        return false;
    }

    boolean isOpen(UUID owner, int vault) {
        return open.containsKey(key(owner, vault));
    }

    private static String key(UUID owner, int vault) {
        return owner + ":" + vault;
    }
}
