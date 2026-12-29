package com.plugin.endervaults;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

/** /ec admin ... Works from the console and for offline players. */
final class AdminCommand {

    private static final List<String> SUBCOMMANDS = Arrays.asList("open", "give", "reset", "clear", "coins", "info", "import", "reload");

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
        if (sub.equals("import")) {
            plugin.importFiles(sender);
            return;
        }
        int required = sub.equals("reset") || sub.equals("info") ? 2
                : sub.equals("open") || sub.equals("give") || sub.equals("clear") ? 3 : sub.equals("coins") ? 4 : -1;
        if (required < 0 || args.length < required) {
            usage(sender);
            return;
        }
        String name = sub.equals("coins") ? args[2] : args[1];
        CompletableFuture<UUID> lookup = plugin.store().find(name);
        BiConsumer<UUID, Throwable> next = (target, error) -> {
            if (error != null) plugin.send(sender, "load-failed");
            else if (target == null) plugin.send(sender, "unknown-player", "player", name);
            else run(sender, sub, args, required, target, name);
        };
        if (sender instanceof Player) Tasks.then(plugin, (Player) sender, lookup, next, target -> {});
        else lookup.whenComplete(next);
    }

    private void run(CommandSender sender, String sub, String[] args, int required, UUID target, String name) {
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
                edit(sender, target, data -> plugin.store().raiseUnlocked(data, vault), data -> {
                    sender.sendMessage(name + " now has " + data.getUnlocked() + " vaults.");
                    Player online = Bukkit.getPlayer(target);
                    if (online != null) plugin.send(online, "vault-received", "vault", data.getUnlocked());
                });
                break;
            case "reset":
                edit(sender, target, data -> plugin.store().setUnlocked(data, 1), data ->
                        sender.sendMessage(name + " is back to 1 vault. Items in locked vaults are kept."));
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
                clear(sender, target, name, vault);
                break;
            default: // info
                edit(sender, target, NOTHING, data -> {
                    sender.sendMessage(name + " (" + target + "): " + data.getUnlocked() + " vaults, " + data.getCoins() + " coins");
                    for (int n = 1; n <= plugin.settings().maxVaults; n++) {
                        int items = data.usedSlots(n);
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
        edit(sender, target, data -> action.equals("set") ? plugin.store().setCoins(data, amount)
                : plugin.store().addCoins(data, action.equals("give") ? amount : -amount), data -> {
            sender.sendMessage(name + " now has " + data.getCoins() + " coins.");
            if (!plugin.settings().useCustomCoins) sender.sendMessage("Note: economy.use-custom-coins is off, so these cannot be spent.");
        });
    }

    private void clear(CommandSender sender, UUID target, String name, int vault) {
        if (plugin.vaults().isOpen(target, vault)) {
            plugin.send(sender, "vault-busy");
            return;
        }
        edit(sender, target, NOTHING, data -> plugin.store().beginEdit(data, vault).whenComplete((reserved, error) -> {
            if (error != null) {
                plugin.send(sender, "load-failed");
            } else if (!reserved) {
                plugin.send(sender, "vault-busy");
            } else {
                if (data.setVault(vault, Collections.<StoredItem>emptyList())) plugin.store().saveVault(data, vault);
                plugin.store().endEdit(data, vault);
                sender.sendMessage("Cleared vault " + vault + " of " + name + ".");
            }
        }));
    }

    private static final Function<PlayerData, CompletableFuture<Void>> NOTHING = data -> CompletableFuture.completedFuture(null);

    /** Loads the player, applies the change, and reports only once it is stored. */
    private void edit(CommandSender sender, UUID target, Function<PlayerData, CompletableFuture<Void>> change, Consumer<PlayerData> report) {
        plugin.store().load(target).thenCompose(data -> change.apply(data).thenApply(done -> data)).whenComplete((data, error) -> {
            if (error != null) plugin.send(sender, "load-failed");
            else report.accept(data);
        });
    }

    private static void usage(CommandSender sender) {
        EnderChestCommand.line(sender, "&e/ec admin open <player> <vault>");
        EnderChestCommand.line(sender, "&e/ec admin give <player> <vault> &7- Unlock up to that vault");
        EnderChestCommand.line(sender, "&e/ec admin reset <player> &7- Lock all but vault 1");
        EnderChestCommand.line(sender, "&e/ec admin clear <player> <vault> &7- Delete its items");
        EnderChestCommand.line(sender, "&e/ec admin coins <give|take|set> <player> <amount>");
        EnderChestCommand.line(sender, "&e/ec admin info <player>");
        EnderChestCommand.line(sender, "&e/ec admin import &7- Copy local files into MySQL");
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
