package com.plugin.endervaults;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;

/** /ec admin ... Works from the console and for offline players. */
final class AdminCommand {

    private static final List<String> SUBCOMMANDS = Arrays.asList("open", "give", "reset", "clear", "coins", "info", "reload");

    private final EnderVaults plugin;

    AdminCommand(EnderVaults plugin) {
        this.plugin = plugin;
    }

    void run(CommandSender sender, String[] args) {
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        if (sub.equals("reload")) {
            plugin.reload();
            sender.sendMessage("EnderVaults configuration reloaded.");
            return;
        }
        int required = sub.equals("reset") || sub.equals("info") ? 2
                : sub.equals("open") || sub.equals("give") || sub.equals("clear") ? 3 : sub.equals("coins") ? 4 : -1;
        if (required < 0 || args.length < required) {
            usage(sender);
            return;
        }
        String name = sub.equals("coins") ? args[2] : args[1];
        UUID target = plugin.names().find(name);
        if (target == null) {
            plugin.send(sender, "unknown-player", "player", name);
            return;
        }
        if (sub.equals("coins")) {
            coins(sender, args[1].toLowerCase(Locale.ROOT), target, name, EnderChestCommand.parse(args[3]));
            return;
        }
        Integer vault = required < 3 ? Integer.valueOf(1) : EnderChestCommand.parse(args[2]);
        if (vault == null || vault < 1 || vault > plugin.settings().maxVaults) {
            plugin.send(sender, "invalid-vault");
            return;
        }
        switch (sub) {
            case "open":
                if (sender instanceof Player) plugin.vaults().openOther((Player) sender, target, vault);
                else plugin.send(sender, "must-be-player");
                break;
            case "give":
                edit(sender, target, data -> {
                    synchronized (data) {
                        data.setUnlocked(Math.max(data.getUnlocked(), vault));
                    }
                    plugin.store().save(data);
                    sender.sendMessage(name + " now has " + data.getUnlocked() + " vaults.");
                    Player online = Bukkit.getPlayer(target);
                    if (online != null) plugin.send(online, "vault-received", "vault", data.getUnlocked());
                });
                break;
            case "reset":
                edit(sender, target, data -> {
                    data.setUnlocked(1);
                    plugin.store().save(data);
                    sender.sendMessage(name + " is back to 1 vault. Items in locked vaults are kept.");
                });
                break;
            case "clear":
                if (vault == 1 && plugin.settings().vanillaFirstVault) {
                    sender.sendMessage("Vault 1 is the vanilla ender chest; clear it with vanilla commands.");
                    break;
                }
                if (args.length < 4 || !args[3].equalsIgnoreCase("confirm")) {
                    sender.sendMessage("This permanently deletes all items. Run: /ec admin clear " + name + " " + vault + " confirm");
                    break;
                }
                edit(sender, target, data -> {
                    if (plugin.vaults().isOpen(target, vault)) {
                        plugin.send(sender, "vault-busy");
                        return;
                    }
                    if (data.setVault(vault, Collections.<StoredItem>emptyList())) plugin.store().save(data);
                    sender.sendMessage("Cleared vault " + vault + " of " + name + ".");
                });
                break;
            default: // info
                edit(sender, target, data -> {
                    sender.sendMessage(name + " (" + target + "): " + data.getUnlocked() + " vaults, " + data.getCoins() + " coins");
                    for (int n = 1; n <= plugin.settings().maxVaults; n++) {
                        int items = data.getVault(n).size();
                        if (items > 0) sender.sendMessage("Vault " + n + ": " + items + " slots used");
                    }
                });
        }
    }

    private void coins(CommandSender sender, String action, UUID target, String name, Integer amount) {
        if (amount == null || amount < 0) {
            plugin.send(sender, "invalid-amount");
            return;
        }
        if (!Arrays.asList("give", "take", "set").contains(action)) {
            usage(sender);
            return;
        }
        edit(sender, target, data -> {
            synchronized (data) {
                long now = action.equals("set") ? amount : action.equals("give") ? (long) data.getCoins() + amount : (long) data.getCoins() - amount;
                data.setCoins((int) Math.max(0, Math.min(Integer.MAX_VALUE, now)));
            }
            plugin.store().save(data);
            sender.sendMessage(name + " now has " + data.getCoins() + " coins.");
            if (!plugin.settings().useCustomCoins) sender.sendMessage("Note: economy.use-custom-coins is off, so these cannot be spent.");
        });
    }

    private void edit(CommandSender sender, UUID target, Consumer<PlayerData> action) {
        plugin.store().load(target).whenComplete((data, error) -> {
            if (error != null) plugin.send(sender, "load-failed");
            else action.accept(data);
        });
    }

    private static void usage(CommandSender sender) {
        EnderChestCommand.line(sender, "&e/ec admin open <player> <vault>");
        EnderChestCommand.line(sender, "&e/ec admin give <player> <vault> &7- Unlock up to that vault");
        EnderChestCommand.line(sender, "&e/ec admin reset <player> &7- Lock all but vault 1");
        EnderChestCommand.line(sender, "&e/ec admin clear <player> <vault> &7- Delete its items");
        EnderChestCommand.line(sender, "&e/ec admin coins <give|take|set> <player> <amount>");
        EnderChestCommand.line(sender, "&e/ec admin info <player>");
        EnderChestCommand.line(sender, "&e/ec admin reload");
    }

    /** @return null to let the server suggest player names */
    List<String> complete(String[] args) {
        boolean coins = args[0].equalsIgnoreCase("coins");
        String typed = args[args.length - 1];
        if (args.length == 1) return EnderChestCommand.matching(SUBCOMMANDS, typed);
        if (args.length == 2) return coins ? EnderChestCommand.matching(Arrays.asList("give", "take", "set"), typed) : null;
        if (args.length == 3) return coins ? null : EnderChestCommand.matching(EnderChestCommand.numbers(plugin), typed);
        return Collections.emptyList();
    }
}
