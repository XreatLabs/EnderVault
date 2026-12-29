package com.plugin.endervaults;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

public class EnderVaults extends JavaPlugin {

    private volatile Settings settings;
    private Storage store;
    private boolean shared;
    private Currencies currencies;
    private VaultManager vaults;
    private PurchaseManager purchases;
    private Menus menus;
    private volatile boolean placeholders;
    private final AtomicBoolean importing = new AtomicBoolean();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        shared = getConfig().getString("storage.type", "file").equalsIgnoreCase("mysql");
        settings = new Settings(getConfig(), shared);

        vaults = new VaultManager(this);
        store = shared ? new MySqlStorage(mySqlConfig(), getDataFolder().toPath().resolve("recovery"), getLogger()) : openFiles();
        currencies = new Currencies(this);
        purchases = new PurchaseManager(this);
        menus = new Menus(this);

        registerVaultPermissions();
        EnderChestCommand command = new EnderChestCommand(this);
        getCommand("echest").setExecutor(command);
        getCommand("echest").setTabCompleter(command);
        getCommand("aec").setExecutor(command);
        getCommand("aec").setTabCompleter(command);
        getServer().getPluginManager().registerEvents(new VaultListener(this), this);

        if (shared) Tasks.repeat(this, vaults::closeUnsafe, 40L);
        Tasks.repeat(this, vaults::autosave, settings.autosaveMinutes * 60L * 20L);

        Plugin papi = getServer().getPluginManager().getPlugin("PlaceholderAPI");
        if (papi != null && papi.isEnabled()) hook(papi);
        for (Player player : Bukkit.getOnlinePlayers()) { // after /reload
            store.joined(player.getUniqueId(), player.getName());
        }
    }

    @Override
    public void onDisable() {
        if (menus == null) return; // startup failed
        vaults.saveAndCloseAll();
        store.close();
    }

    void reload() {
        reloadConfig();
        settings = new Settings(getConfig(), shared); // changing the storage needs a restart
        registerVaultPermissions();
    }

    void hook(Plugin enabled) {
        if (!enabled.getName().equals("PlaceholderAPI")) return;
        try {
            PlaceholderHook.install(this);
            placeholders = true;
        } catch (RuntimeException | LinkageError e) {
            getLogger().log(Level.WARNING, "Could not hook into PlaceholderAPI", e);
        }
    }

    private Path playerFiles() {
        return getDataFolder().toPath().resolve("players");
    }

    private NameIndex loadNames() {
        NameIndex names = new NameIndex(getDataFolder().toPath().resolve("names.tsv"));
        try {
            names.load();
        } catch (IOException e) {
            getLogger().log(Level.WARNING, "Could not read names.tsv. Offline players are found again once they join.", e);
        }
        return names;
    }

    private Storage openFiles() {
        return new FileStorage(playerFiles(), loadNames(), getLogger(), vaults::hasOpenVault);
    }

    private MySqlStorage.Config mySqlConfig() {
        ConfigurationSection section = getConfig().getConfigurationSection("storage.mysql");
        MySqlStorage.Config config = new MySqlStorage.Config();
        config.host = section.getString("host", "localhost");
        config.port = section.getInt("port", 3306);
        config.database = section.getString("database", "minecraft");
        config.username = section.getString("username", "");
        config.password = section.getString("password", "");
        config.prefix = section.getString("table-prefix", "endervaults_");
        config.ssl = section.getBoolean("use-ssl");
        if (settings.vanillaFirstVault) {
            getLogger().warning("vault-1-is-enderchest is true, so vault 1 is not shared between servers. Set it to auto to share it.");
        }
        return config;
    }

    void importFiles(CommandSender sender) {
        if (!shared) sender.sendMessage("Set storage.type to mysql and restart first.");
        else if (importing.compareAndSet(false, true)) {
            new Thread(() -> {
                try {
                    new FileImport(playerFiles(), loadNames(), (MySqlStorage) store, getLogger()).run(sender::sendMessage);
                } finally {
                    importing.set(false);
                }
            }, "EnderVaults-Import").start();
        } else sender.sendMessage("An import is already running.");
    }

    /** Bukkit has no wildcards, so every numbered permission has to exist to get its default. */
    private void registerVaultPermissions() {
        Map<String, Boolean> all = new HashMap<>();
        for (int n = 1; n <= settings.maxVaults; n++) {
            register("endervaults.open." + n, "Allows opening vault " + n, PermissionDefault.TRUE, null);
            register("endervaults.vaults." + n, "Grants " + n + " vaults for free", PermissionDefault.FALSE, null);
            all.put("endervaults.open." + n, true);
        }
        for (int n = 1; n <= 6; n++) {
            register("endervaults.rows." + n, "Vaults have " + n + " rows", PermissionDefault.FALSE, null);
        }
        register("endervaults.open.*", "Allows opening every vault", PermissionDefault.TRUE, all);
    }

    private void register(String name, String description, PermissionDefault def, Map<String, Boolean> children) {
        if (getServer().getPluginManager().getPermission(name) == null) {
            getServer().getPluginManager().addPermission(new Permission(name, description, def, children));
        }
    }

    /** An inventory title from config.yml, with PlaceholderAPI support. */
    String title(Player player, String path, Object... replacements) {
        String title = settings.text(path, replacements);
        if (!placeholders) return title;
        try {
            return PlaceholderHook.fill(player, title);
        } catch (RuntimeException | LinkageError e) {
            getLogger().log(Level.WARNING, "PlaceholderAPI failed on " + path, e);
            return title;
        }
    }

    /** Sends a message from config.yml. */
    void send(CommandSender target, String key, Object... replacements) {
        String text = settings.text("messages." + key, replacements);
        if (!text.isEmpty()) target.sendMessage(settings.text("messages.prefix") + text);
    }

    Settings settings() { return settings; }
    Storage store() { return store; }
    Currencies currencies() { return currencies; }
    VaultManager vaults() { return vaults; }
    PurchaseManager purchases() { return purchases; }
    Menus menus() { return menus; }
}
