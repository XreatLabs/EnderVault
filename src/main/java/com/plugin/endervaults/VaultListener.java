package com.plugin.endervaults;

import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.PluginEnableEvent;
import org.bukkit.inventory.InventoryHolder;

import java.util.function.Consumer;

final class VaultListener implements Listener {

    private final EnderVaults plugin;

    VaultListener(EnderVaults plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        plugin.store().joined(player.getUniqueId(), player.getName());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        plugin.store().left(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onClick(InventoryClickEvent event) {
        InventoryHolder holder = event.getInventory().getHolder();
        if (!(holder instanceof Menu)) return;
        event.setCancelled(true);
        Consumer<ClickType> action = ((Menu) holder).actions.get(event.getRawSlot());
        if (action == null || !(event.getWhoClicked() instanceof Player)) return;
        Player player = (Player) event.getWhoClicked();
        ClickType click = event.getClick();
        // Inventories must not be opened from inside a click event.
        Tasks.run(plugin, player, () -> action.accept(click));
        ((Menu) holder).actions.clear(); // one click per menu, so a double click cannot act twice
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof Menu) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent event) {
        InventoryHolder holder = event.getInventory().getHolder();
        if (holder instanceof VaultHolder) plugin.vaults().closed((VaultHolder) holder, event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getClickedBlock().getType() != Material.ENDER_CHEST) return;
        Player player = event.getPlayer();
        Settings settings = plugin.settings();
        if (!settings.enderChestMenu || settings.disabledWorlds.contains(player.getWorld().getName())
                || !player.hasPermission("endervaults.use")) return;
        if (player.isSneaking() && player.getItemInHand() != null && player.getItemInHand().getType() != Material.AIR) return;
        if (event.getClickedBlock().getRelative(BlockFace.UP).getType().isOccluding()) return; // chest is blocked
        boolean several = hasSeveralVaults(player);
        if (!several && settings.vanillaFirstVault) return; // the block already does the right thing
        event.setCancelled(true);
        openFor(player, several);
    }

    /** Clicks on air always arrive cancelled, so this cannot use ignoreCancelled. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onUseItem(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR || event.useItemInHand() == Event.Result.DENY) return;
        if (event.getItem() == null || event.getItem().getType() != Material.ENDER_CHEST) return;
        Player player = event.getPlayer();
        if (!plugin.settings().openFromHand || !player.hasPermission("endervaults.interact")) return;
        event.setCancelled(true);
        openFor(player, hasSeveralVaults(player));
    }

    private boolean hasSeveralVaults(Player player) {
        PlayerData data = plugin.store().cached(player.getUniqueId());
        return data != null && plugin.vaults().unlocked(player, data) > 1;
    }

    private void openFor(Player player, boolean menu) {
        Tasks.run(plugin, player, () -> {
            if (menu) plugin.menus().openList(player);
            else plugin.vaults().openOwn(player, 1);
        });
    }

    @EventHandler(ignoreCancelled = true)
    public void onFireworkDamage(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Firework && event.getDamager().hasMetadata(PurchaseManager.FIREWORK_TAG)) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onPluginEnable(PluginEnableEvent event) {
        plugin.hook(event.getPlugin());
    }
}
