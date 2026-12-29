package com.plugin.endervaults;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;

final class Menus {

    private final EnderVaults plugin;

    Menus(EnderVaults plugin) {
        this.plugin = plugin;
    }

    void openList(Player player) {
        plugin.vaults().withData(player, data -> {
            Settings settings = plugin.settings();
            int unlocked = plugin.vaults().unlocked(player, data);
            Menu menu = create(settings.menuSize, plugin.title(player, "gui.title"));
            for (int n = 1; n <= settings.maxVaults; n++) {
                final int vault = n;
                if (n <= unlocked) {
                    List<String> lore = new ArrayList<>();
                    if (n > 1 || !settings.vanillaFirstVault) {
                        lore.add("&7Slots used: &f" + data.getVault(n).size() + "/" + plugin.vaults().rows(player) * 9);
                    }
                    lore.add("&eClick to open");
                    menu.inventory.setItem(n - 1, icon(Compat.item(settings.material("unlocked-material"), Material.EMERALD_BLOCK),
                            n, "&a&lVault " + n, lore));
                    menu.actions.put(n - 1, click -> plugin.vaults().openOwn(player, vault));
                } else {
                    boolean next = n == unlocked + 1;
                    List<String> lore = price(n);
                    lore.add(!settings.isForSale(n) ? "&7Not for sale" : next ? "&eClick to buy" : "&7Unlock vault " + (n - 1) + " first");
                    menu.inventory.setItem(n - 1, icon(Compat.item(settings.material("locked-material"), Material.REDSTONE_BLOCK),
                            n, "&c&lVault " + n + " &7(locked)", lore));
                    if (next && settings.isForSale(n)) menu.actions.put(n - 1, click -> openConfirm(player, vault));
                }
            }
            List<String> info = new ArrayList<>();
            info.add("&7Unlocked: &a" + unlocked + "&7/&a" + settings.maxVaults);
            info.addAll(plugin.currencies().describe(player, data));
            info.add("&7Commands: &e/ec help");
            menu.inventory.setItem(settings.menuSize - 5, icon(new ItemStack(Material.BOOK), 1, "&b&lEnderVaults", info));
            fill(menu);
            player.openInventory(menu.inventory);
        });
    }

    void openConfirm(Player player, int vault) {
        Settings settings = plugin.settings();
        Menu menu = create(27, plugin.title(player, "gui.confirm-title", "vault", vault));
        double money = settings.moneyCost(vault);
        int coins = settings.coinsCost(vault);
        if (money <= 0 && coins <= 0) {
            option(menu, 11, "EMERALD", "&a&lUnlock for free", player, vault, PurchaseManager.Method.ANY);
        }
        if (money > 0) {
            option(menu, 11, "GOLD_INGOT", "&a&lPay " + plugin.currencies().formatMoney(money), player, vault, PurchaseManager.Method.MONEY);
        }
        if (coins > 0) {
            option(menu, money > 0 ? 13 : 11, "EMERALD", "&a&lPay " + coins + " coins", player, vault, PurchaseManager.Method.COINS);
        }
        menu.inventory.setItem(15, icon(Compat.item("BARRIER", Material.REDSTONE_BLOCK), 1, "&c&lCancel", new ArrayList<>()));
        menu.actions.put(15, click -> openList(player));
        fill(menu);
        player.openInventory(menu.inventory);
    }

    private void option(Menu menu, int slot, String material, String name, Player player, int vault, PurchaseManager.Method method) {
        menu.inventory.setItem(slot, icon(Compat.item(material, Material.GOLD_INGOT), 1, name, new ArrayList<>()));
        menu.actions.put(slot, click -> {
            plugin.purchases().buy(player, vault, method);
            openList(player);
        });
    }

    private List<String> price(int vault) {
        Settings settings = plugin.settings();
        List<String> lore = new ArrayList<>();
        if (!settings.isForSale(vault)) return lore;
        double money = settings.moneyCost(vault);
        int coins = settings.coinsCost(vault);
        if (money > 0) lore.add("&7Price: &6" + plugin.currencies().formatMoney(money));
        if (coins > 0) lore.add((money > 0 ? "&7or: &e" : "&7Price: &e") + coins + " coins");
        if (money <= 0 && coins <= 0) lore.add("&7Price: &afree");
        return lore;
    }

    private static Menu create(int size, String title) {
        Menu menu = new Menu();
        menu.inventory = Bukkit.createInventory(menu, size, Compat.title(title));
        return menu;
    }

    private void fill(Menu menu) {
        ItemStack filler = icon(Compat.item(plugin.settings().material("filler-material"), Material.STONE), 1, " ", new ArrayList<>());
        for (int i = 0; i < menu.inventory.getSize(); i++) {
            if (menu.inventory.getItem(i) == null) menu.inventory.setItem(i, filler);
        }
    }

    private static ItemStack icon(ItemStack item, int amount, String name, List<String> lore) {
        item.setAmount(amount);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return item; // e.g. AIR configured as filler
        meta.setDisplayName(Compat.color(name));
        List<String> colored = new ArrayList<>();
        for (String line : lore) colored.add(Compat.color(line));
        meta.setLore(colored);
        item.setItemMeta(meta);
        return item;
    }
}
