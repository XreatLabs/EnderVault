package com.plugin.endervaults;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Papers over API differences by checking what exists, never by parsing version numbers. */
final class Compat {

    /** Data values of coloured blocks before 1.13. */
    private static final List<String> COLORS = Arrays.asList("WHITE", "ORANGE", "MAGENTA", "LIGHT_BLUE",
            "YELLOW", "LIME", "PINK", "GRAY", "LIGHT_GRAY", "CYAN", "PURPLE", "BLUE", "BROWN", "GREEN", "RED", "BLACK");
    private static final String PANE = "_STAINED_GLASS_PANE";

    private static final boolean MODERN_SOUNDS = Material.getMaterial("SHIELD") != null; // 1.9+
    private static final boolean SHORT_TITLES = !MODERN_SOUNDS;

    private static final boolean HEX_COLORS = Material.getMaterial("NETHERITE_INGOT") != null; // 1.16+
    private static final Pattern HEX = Pattern.compile("&#([0-9a-fA-F]{6})");

    private Compat() {}

    /** Translates &a and &#rrggbb. Servers that cannot show hex colors ignore them. */
    static String color(String text) {
        Matcher matcher = HEX.matcher(text);
        StringBuffer result = new StringBuffer();
        while (matcher.find()) {
            matcher.appendReplacement(result, HEX_COLORS ? "&x" + matcher.group(1).replaceAll("(.)", "&$1") : "");
        }
        matcher.appendTail(result);
        return result.toString().replaceAll("&([0-9a-fk-orxA-FK-ORX])", "\u00a7$1");
    }

    @SuppressWarnings("deprecation")
    static ItemStack item(String modernName, Material fallback) {
        String name = modernName.toUpperCase(Locale.ROOT).trim();
        Material material = Material.getMaterial(name);
        if (material != null) return new ItemStack(material);
        if (name.endsWith(PANE)) {
            int color = COLORS.indexOf(name.substring(0, name.length() - PANE.length()));
            Material legacy = Material.getMaterial("STAINED_GLASS_PANE");
            if (legacy != null && color >= 0) return new ItemStack(legacy, 1, (short) color);
        }
        return new ItemStack(fallback);
    }

    /** Old clients disconnect when an inventory title is longer than 32 characters. */
    static String title(String title) {
        return SHORT_TITLES && title.length() > 32 ? title.substring(0, 32) : title;
    }

    static void playOpen(Player player) {
        play(player, "block.ender_chest.open", "random.chestopen");
    }

    static void playUnlock(Player player) {
        play(player, "entity.player.levelup", "random.levelup");
    }

    static void playDeny(Player player) {
        play(player, "entity.villager.no", "mob.villager.no");
    }

    private static void play(Player player, String modern, String legacy) {
        player.playSound(player.getLocation(), MODERN_SOUNDS ? modern : legacy, 0.6f, 1f);
    }
}
