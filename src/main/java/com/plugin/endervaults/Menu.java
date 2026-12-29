package com.plugin.endervaults;

import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/** A read-only menu. Recognised by its holder, so renamed titles cannot break or spoof it. */
final class Menu implements InventoryHolder {

    final Map<Integer, Consumer<ClickType>> actions = new HashMap<>();
    Inventory inventory;

    @Override
    public Inventory getInventory() {
        return inventory;
    }
}
