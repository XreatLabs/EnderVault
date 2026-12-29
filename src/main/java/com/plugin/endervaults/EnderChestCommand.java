package com.plugin.endervaults;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

final class EnderChestCommand implements TabExecutor {

    private final EnderVaults plugin;
    private final AdminCommand admin;

    EnderChestCommand(EnderVaults plugin) {
        this.plugin = plugin;
        this.admin = new AdminCommand(plugin);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equals("aec")) {
            if (!sender.hasPermission("endervaults.admin")) plugin.send(sender, "no-permission");
            else if (args.length == 0) sender.sendMessage("Usage: /aec <player> [number]");
            else admin.run(sender, new String[]{"open", args[0], args.length > 1 ? args[1] : "1"});
            return true;
        }
        String sub = args.length == 0 ? "1" : args[0].toLowerCase(Locale.ROOT);
        if (sub.equals("admin")) {
            if (sender.hasPermission("endervaults.admin")) admin.run(sender, Arrays.copyOfRange(args, 1, args.length));
            else plugin.send(sender, "no-permission");
            return true;
        }
        if (sub.equals("help")) {
            help(sender);
            return true;
        }
        if (!(sender instanceof Player)) {
            plugin.send(sender, "must-be-player");
            return true;
        }
        Player player = (Player) sender;
        if (!player.hasPermission("endervaults.use")) {
            plugin.send(player, "no-permission");
            return true;
        }
        if (sub.equals("list")) {
            plugin.menus().openList(player);
        } else if (sub.equals("buy")) {
            Integer vault = args.length < 2 ? null : parse(args[1]);
            if (vault == null) plugin.send(player, "invalid-vault");
            else plugin.purchases().buy(player, vault, PurchaseManager.Method.ANY, () -> {});
        } else {
            Integer vault = parse(sub);
            if (vault == null) plugin.send(player, "invalid-command");
            else plugin.vaults().openOwn(player, vault);
        }
        return true;
    }

    private void help(CommandSender sender) {
        line(sender, "&6EnderVaults &7" + plugin.getDescription().getVersion());
        line(sender, "&e/ec [number] &7- Open a vault");
        line(sender, "&e/ec list &7- Show all vaults");
        line(sender, "&e/ec buy <number> &7- Buy a vault");
        if (sender.hasPermission("endervaults.admin")) {
            line(sender, "&e/aec <player> [number] &7- Open another player's vault");
            line(sender, "&e/ec admin &7- Admin commands");
        }
    }

    static void line(CommandSender sender, String text) {
        sender.sendMessage(Compat.color(text));
    }

    static Integer parse(String text) {
        try {
            return Integer.valueOf(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equals("aec")) {
            if (!sender.hasPermission("endervaults.admin")) return Collections.emptyList();
            return args.length == 1 ? null : args.length == 2 ? matching(numbers(plugin), args[1]) : Collections.<String>emptyList();
        }
        if (args.length > 1 && args[0].equalsIgnoreCase("admin")) {
            return sender.hasPermission("endervaults.admin")
                    ? admin.complete(Arrays.copyOfRange(args, 1, args.length)) : Collections.<String>emptyList();
        }
        List<String> options = new ArrayList<>();
        if (args.length == 1) {
            options.addAll(Arrays.asList("list", "buy", "help"));
            if (sender.hasPermission("endervaults.admin")) options.add("admin");
        }
        if (args.length == 1 || (args.length == 2 && args[0].equalsIgnoreCase("buy"))) options.addAll(numbers(plugin));
        return matching(options, args[args.length - 1]);
    }

    static List<String> numbers(EnderVaults plugin) {
        List<String> numbers = new ArrayList<>();
        for (int n = 1; n <= plugin.settings().maxVaults; n++) numbers.add(String.valueOf(n));
        return numbers;
    }

    static List<String> matching(List<String> options, String typed) {
        List<String> result = new ArrayList<>();
        for (String option : options) {
            if (option.toLowerCase(Locale.ROOT).startsWith(typed.toLowerCase(Locale.ROOT))) result.add(option);
        }
        return result;
    }
}
