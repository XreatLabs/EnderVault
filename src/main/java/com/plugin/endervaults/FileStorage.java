package com.plugin.endervaults;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Loads and saves one file per player. All disk access happens on a single thread,
 * so a load that follows a save always sees that save.
 */
final class FileStorage implements Storage {

    private static final long IDLE_MILLIS = TimeUnit.MINUTES.toMillis(5);

    private static final class Entry {
        final CompletableFuture<PlayerData> future = new CompletableFuture<>();
        volatile long lastUsed = System.currentTimeMillis();
    }

    private final Path folder;
    private final NameIndex names;
    private final Logger logger;
    private final Predicate<UUID> inUse;
    private final Map<UUID, Entry> cache = new ConcurrentHashMap<>();
    private final Map<UUID, PlayerData> unsaved = new ConcurrentHashMap<>();
    private final Set<UUID> online = ConcurrentHashMap.newKeySet();
    private final ScheduledExecutorService io = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "EnderVaults-IO");
        thread.setDaemon(true);
        return thread;
    });

    /** @param inUse tells whether a player's vaults are open and must stay in memory */
    FileStorage(Path folder, NameIndex names, Logger logger, Predicate<UUID> inUse) {
        this.folder = folder;
        this.names = names;
        this.logger = logger;
        this.inUse = inUse;
        io.scheduleWithFixedDelay(this::maintain, 1, 1, TimeUnit.MINUTES);
        io.scheduleWithFixedDelay(this::flushNames, 10, 10, TimeUnit.SECONDS);
    }

    /** Completes exceptionally when a file is damaged; the file is then left untouched. */
    @Override
    public CompletableFuture<PlayerData> load(UUID id) {
        Entry created = new Entry();
        Entry entry = cache.putIfAbsent(id, created);
        if (entry != null) {
            entry.lastUsed = System.currentTimeMillis();
            return entry.future;
        }
        io.execute(() -> {
            try {
                created.future.complete(read(id));
            } catch (Exception e) {
                cache.remove(id, created);
                logger.log(Level.SEVERE, "Could not read " + file(id) + ". The file was not changed.", e);
                created.future.completeExceptionally(e);
            }
        });
        return created.future;
    }

    @Override
    public PlayerData cached(UUID id) {
        Entry entry = cache.get(id);
        if (entry == null) return null;
        try {
            return entry.future.getNow(null);
        } catch (CompletionException e) {
            return null;
        }
    }

    private void save(PlayerData data) {
        unsaved.put(data.owner, data);
        try {
            io.execute(() -> write(data));
        } catch (RejectedExecutionException e) { // already shutting down
            write(data);
        }
    }

    @Override
    public void joined(UUID id, String name) {
        names.seen(id, name);
        online.add(id);
        load(id);
    }

    @Override
    public void left(UUID id) {
        online.remove(id);
        Entry entry = cache.get(id);
        if (entry != null) entry.lastUsed = System.currentTimeMillis();
    }

    @Override
    public CompletableFuture<UUID> find(String name) {
        return CompletableFuture.completedFuture(names.find(name));
    }

    // Only this server uses the files, so nothing has to be reserved.
    @Override
    public CompletableFuture<Boolean> beginEdit(PlayerData data, int vault) {
        return CompletableFuture.completedFuture(true);
    }

    @Override
    public boolean mayEdit(PlayerData data, int vault) {
        return true;
    }

    @Override
    public void endEdit(PlayerData data, int vault) {}

    @Override
    public void saveVault(PlayerData data, int vault) {
        save(data);
    }

    private CompletableFuture<Void> saved(PlayerData data) {
        save(data);
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public CompletableFuture<Void> raiseUnlocked(PlayerData data, int vaults) {
        synchronized (data) {
            data.setUnlocked(Math.max(data.getUnlocked(), vaults));
        }
        return saved(data);
    }

    @Override
    public CompletableFuture<Void> setUnlocked(PlayerData data, int vaults) {
        data.setUnlocked(vaults);
        return saved(data);
    }

    @Override
    public CompletableFuture<Void> setCoins(PlayerData data, int coins) {
        data.setCoins(coins);
        return saved(data);
    }

    @Override
    public CompletableFuture<Void> addCoins(PlayerData data, int amount) {
        data.addCoins(amount);
        return saved(data);
    }

    @Override
    public CompletableFuture<Boolean> buyWithCoins(PlayerData data, int vault, int price) {
        synchronized (data) {
            if (!data.takeCoins(price)) return CompletableFuture.completedFuture(false);
            data.setUnlocked(Math.max(data.getUnlocked(), vault));
        }
        save(data);
        return CompletableFuture.completedFuture(true);
    }

    private void flushNames() {
        try {
            names.flush();
        } catch (IOException | RuntimeException e) {
            logger.log(Level.SEVERE, "Could not save names.tsv. It will be retried.", e);
        }
    }

    @Override
    public void close() {
        io.shutdown();
        try {
            if (!io.awaitTermination(30, TimeUnit.SECONDS)) logger.severe("Timed out while saving vaults!");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        for (PlayerData data : unsaved.values()) write(data);
        flushNames();
    }

    private PlayerData read(UUID id) throws IOException {
        Path file = file(id);
        return Files.exists(file) ? PlayerData.decode(id, Files.readAllBytes(file)) : new PlayerData(id);
    }

    private void write(PlayerData data) {
        if (!unsaved.remove(data.owner, data)) return; // an earlier write already included this change
        try {
            AtomicFile.write(file(data.owner), data.encode());
        } catch (IOException | RuntimeException e) {
            unsaved.put(data.owner, data);
            logger.log(Level.SEVERE, "Could not save " + file(data.owner) + ". It will be retried.", e);
        }
    }

    private void maintain() {
        for (PlayerData data : unsaved.values()) write(data);
        long cutoff = System.currentTimeMillis() - IDLE_MILLIS;
        for (Map.Entry<UUID, Entry> cached : cache.entrySet()) {
            UUID id = cached.getKey();
            if (cached.getValue().lastUsed < cutoff && !online.contains(id) && !unsaved.containsKey(id) && !inUse.test(id)) {
                cache.remove(id, cached.getValue());
            }
        }
    }

    private Path file(UUID id) {
        return folder.resolve(id + ".dat");
    }
}
