package com.plugin.endervaults;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

import java.util.ArrayList;
import java.util.List;

/** Identifies an open vault. Everyone looking at the same vault shares one of these. */
final class VaultHolder implements InventoryHolder {

    final PlayerData data;
    final int vault;
    /** Items that could not be placed: unreadable on this server version, or no room. Saved back unchanged. */
    final List<StoredItem> withheld = new ArrayList<>();
    Inventory inventory;

    VaultHolder(PlayerData data, int vault) {
        this.data = data;
        this.vault = vault;
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }
}
