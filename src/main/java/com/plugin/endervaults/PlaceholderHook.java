package com.plugin.endervaults;

import me.clip.placeholderapi.PlaceholderAPI;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.entity.Player;

/** %endervaults_unlocked%, %endervaults_max_vaults%, %endervaults_coins% */
final class PlaceholderHook extends PlaceholderExpansion {

    private final EnderVaults plugin;

    private PlaceholderHook(EnderVaults plugin) {
        this.plugin = plugin;
    }

    static void install(EnderVaults plugin) {
        new PlaceholderHook(plugin).register();
    }

    static String fill(Player player, String text) {
        return PlaceholderAPI.setPlaceholders(player, text);
    }

    @Override public String getIdentifier() { return "endervaults"; }
    @Override public String getAuthor() { return "xreatlabs"; }
    @Override public String getVersion() { return plugin.getDescription().getVersion(); }
    @Override public boolean persist() { return true; }

    @Override
    public String onPlaceholderRequest(Player player, String name) {
        if (name.equals("max_vaults")) return String.valueOf(plugin.settings().maxVaults);
        if (player == null) return "";
        switch (name) {
            case "unlocked":
            case "coins":
                PlayerData data = plugin.store().cached(player.getUniqueId());
                if (data == null) return ""; // still loading
                return String.valueOf(name.equals("coins") ? data.getCoins() : plugin.vaults().unlocked(player, data));
            default: return null;
        }
    }
}
