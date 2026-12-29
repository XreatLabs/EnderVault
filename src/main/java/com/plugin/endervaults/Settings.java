package com.plugin.endervaults;

import org.bukkit.configuration.file.FileConfiguration;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Validated, immutable view of config.yml. Replaced as a whole on reload. */
final class Settings {

    private final FileConfiguration config;

    final int maxVaults;
    final int vaultRows;
    final boolean vanillaFirstVault;
    final int autosaveMinutes;
    final Set<String> disabledWorlds;
    final int menuSize;
    final boolean useVault, usePlayerPoints, useCustomCoins;
    final boolean openFromHand, enderChestMenu, purchasePrompt, fireworks, sounds;

    /** @param shared whether vaults are shared between servers */
    Settings(FileConfiguration config, boolean shared) {
        this.config = config;
        maxVaults = clamp(config.getInt("max-vaults"), 1, 45);
        vaultRows = clamp(config.getInt("vault-rows"), 1, 6);
        String vanilla = config.getString("vault-1-is-enderchest", "auto");
        vanillaFirstVault = vanilla.equalsIgnoreCase("auto") ? !shared : Boolean.parseBoolean(vanilla);
        autosaveMinutes = clamp(config.getInt("autosave-minutes"), 1, 1440);
        List<String> worlds = config.getStringList("disabled-worlds");
        disabledWorlds = new HashSet<>(worlds);

        int iconRows = (maxVaults + 8) / 9;
        int needed = Math.min(6, iconRows <= 3 ? iconRows + 2 : iconRows + 1);
        menuSize = Math.max(needed, clamp(config.getInt("gui.size") / 9, 1, 6)) * 9;

        useVault = config.getBoolean("economy.use-vault");
        usePlayerPoints = config.getBoolean("economy.use-playerpoints");
        useCustomCoins = config.getBoolean("economy.use-custom-coins");
        openFromHand = config.getBoolean("features.open-from-hand");
        enderChestMenu = config.getBoolean("features.enderchest-opens-menu");
        purchasePrompt = config.getBoolean("features.auto-purchase-prompt");
        fireworks = config.getBoolean("features.unlock-fireworks");
        sounds = config.getBoolean("features.sounds");
    }

    boolean isForSale(int vault) {
        return config.contains("vaults." + vault);
    }

    double moneyCost(int vault) {
        return Math.max(0, config.getDouble("vaults." + vault + ".cost-money"));
    }

    int coinsCost(int vault) {
        return Math.max(0, config.getInt("vaults." + vault + ".cost-coins"));
    }

    String material(String key) {
        return config.getString("gui." + key, "");
    }

    /** Coloured text with %name% placeholders filled from name, value pairs. */
    String text(String path, Object... replacements) {
        String text = Compat.color(config.getString(path, ""));
        for (int i = 0; i + 1 < replacements.length; i += 2) {
            text = text.replace("%" + replacements[i] + "%", String.valueOf(replacements[i + 1]));
        }
        return text;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
