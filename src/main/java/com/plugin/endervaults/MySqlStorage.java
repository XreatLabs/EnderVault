package com.plugin.endervaults;

import org.mariadb.jdbc.Driver;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Shares vaults between servers.
 *
 * A vault can be edited by one server at a time. The lock is a random token stored in the vault's
 * row, valid for a limited time and renewed while the vault is open, so a crashed server cannot
 * keep it forever. Every write names its token: if another server took over in the meantime the
 * write matches no row, which makes overwriting newer contents impossible.
 *
 * Contents that could not be written are kept in a recovery file until they are.
 * All database work happens on one thread, in order.
 */
final class MySqlStorage implements Storage {

    static final class Config {
        String host = "localhost", database, username, password, prefix = "endervaults_";
        int port = 3306;
        boolean ssl;
        int lockSeconds = 60;
        /** How long opening waits for another server to finish saving. */
        long waitMillis = 5000;
    }

    private interface Query<T> {
        T run(Connection connection) throws SQLException, IOException;
    }

    private static final class Lock {
        final UUID owner;
        final int vault;
        final String token;
        volatile long renewed;
        // Only used on the database thread:
        List<StoredItem> unsaved;
        boolean ending;

        Lock(UUID owner, int vault, String token) {
            this.owner = owner;
            this.vault = vault;
            this.token = token;
        }
    }

    private final Config config;
    private final Path recovery;
    private final Logger logger;
    private final String players, vaults;
    private final Map<UUID, PlayerData> cache = new ConcurrentHashMap<>();
    private final Set<UUID> online = ConcurrentHashMap.newKeySet();
    private final Map<String, Lock> locks = new ConcurrentHashMap<>();
    private final ScheduledExecutorService db = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "EnderVaults-MySQL");
        thread.setDaemon(true);
        // The driver looks up its login methods through this, and servers set it to their own loader.
        thread.setContextClassLoader(MySqlStorage.class.getClassLoader());
        return thread;
    });

    // Only used on the database thread:
    private Connection connection;
    private long connectionUsed;
    private boolean tablesReady, reportedDown, recovered;
    /** While MySQL is down, fail quickly instead of letting every request wait for a timeout. */
    private long retryAt = System.nanoTime();
    private volatile boolean closing;

    MySqlStorage(Config config, Path recovery, Logger logger) {
        this.config = config;
        this.recovery = recovery;
        this.logger = logger;
        String prefix = config.prefix.replaceAll("[^A-Za-z0-9_]", "");
        players = "`" + prefix + "players`";
        vaults = "`" + prefix + "vaults`";
        long renew = Math.max(1, config.lockSeconds / 4);
        db.execute(this::maintain);
        db.scheduleWithFixedDelay(this::maintain, renew, renew, TimeUnit.SECONDS);
        db.scheduleWithFixedDelay(this::refreshOnline, 60, 60, TimeUnit.SECONDS);
    }

    // ---- Connection ----

    private Connection connect() throws SQLException {
        if (connection != null) {
            if (System.nanoTime() - connectionUsed < TimeUnit.SECONDS.toNanos(5) || connection.isValid(3)) return connection;
            disconnect();
        }
        Properties properties = new Properties();
        properties.setProperty("user", config.username);
        properties.setProperty("password", config.password);
        properties.setProperty("connectTimeout", "5000");
        properties.setProperty("socketTimeout", "10000");
        properties.setProperty("useSsl", String.valueOf(config.ssl));
        // MySQL 8 needs this to log in without SSL.
        properties.setProperty("allowPublicKeyRetrieval", "true");
        // Created directly: DriverManager could hand us a driver from another plugin.
        Connection created = new Driver().connect("jdbc:mariadb://" + config.host + ":" + config.port + "/" + config.database, properties);
        if (created == null) throw new SQLException("Invalid MySQL settings");
        connection = created;
        if (!tablesReady) {
            try (Statement statement = created.createStatement()) {
                statement.execute("CREATE TABLE IF NOT EXISTS " + players + " (uuid CHAR(36) NOT NULL PRIMARY KEY, "
                        + "name VARCHAR(64) NOT NULL DEFAULT '', last_seen BIGINT NOT NULL DEFAULT 0, "
                        + "unlocked INT NOT NULL DEFAULT 1, coins INT NOT NULL DEFAULT 0, INDEX (name)) "
                        + "ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
                statement.execute("CREATE TABLE IF NOT EXISTS " + vaults + " (uuid CHAR(36) NOT NULL, vault INT NOT NULL, "
                        + "items INT NOT NULL DEFAULT 0, data MEDIUMBLOB NULL, lock_token CHAR(36) NULL, "
                        + "lock_until BIGINT NOT NULL DEFAULT 0, saved_token CHAR(36) NULL, PRIMARY KEY (uuid, vault)) "
                        + "ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
            }
            tablesReady = true;
        }
        if (reportedDown) logger.info("Connected to MySQL again.");
        reportedDown = false;
        return created;
    }

    private void disconnect() {
        try {
            if (connection != null) connection.close();
        } catch (SQLException e) {
            // It is being discarded anyway.
        }
        connection = null;
    }

    private <T> T query(Query<T> query) throws SQLException, IOException {
        try {
            if (reportedDown && (closing || System.nanoTime() - retryAt < 0)) throw new SQLException("MySQL is not reachable");
            T result = query.run(connect());
            connectionUsed = System.nanoTime();
            return result;
        } catch (SQLException e) {
            if (connection != null || !reportedDown || System.nanoTime() - retryAt >= 0) retryAt = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            disconnect(); // unknown state; start clean next time
            if (!reportedDown) logger.log(Level.SEVERE, "MySQL problem: " + e.getMessage() + ". Vaults stay closed until it works again.");
            reportedDown = true;
            throw e;
        }
    }

    private <T> CompletableFuture<T> submit(Query<T> query) {
        CompletableFuture<T> future = new CompletableFuture<>();
        try {
            db.execute(() -> {
                try {
                    future.complete(query(query));
                } catch (Exception e) {
                    future.completeExceptionally(e);
                }
            });
        } catch (RejectedExecutionException e) {
            future.completeExceptionally(e);
        }
        return future;
    }

    private static int update(Connection connection, String sql, Object... values) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) statement.setObject(i + 1, values[i]);
            return statement.executeUpdate();
        }
    }

    // ---- Players ----

    @Override
    public void joined(UUID id, String name) {
        online.add(id);
        submit(c -> {
            ensurePlayer(c, id);
            String shortName = name.length() > 64 ? name.substring(0, 64) : name;
            update(c, "UPDATE " + players + " SET name = ?, last_seen = UNIX_TIMESTAMP() WHERE uuid = ?", shortName, id.toString());
            return refresh(c, id);
        });
    }

    @Override
    public void left(UUID id) {
        online.remove(id);
    }

    @Override
    public CompletableFuture<PlayerData> load(UUID id) {
        return submit(c -> refresh(c, id));
    }

    @Override
    public PlayerData cached(UUID id) {
        return cache.get(id);
    }

    @Override
    public CompletableFuture<UUID> find(String name) {
        return submit(c -> {
            try (PreparedStatement statement = c.prepareStatement(
                    "SELECT uuid FROM " + players + " WHERE name = ? ORDER BY last_seen DESC LIMIT 1")) {
                statement.setString(1, name);
                try (ResultSet row = statement.executeQuery()) {
                    return row.next() ? UUID.fromString(row.getString(1)) : null;
                }
            }
        });
    }

    private PlayerData refresh(Connection c, UUID id) throws SQLException {
        int unlocked = 1, coins = 0;
        Map<Integer, Integer> used = new HashMap<>();
        try (PreparedStatement statement = c.prepareStatement("SELECT unlocked, coins FROM " + players + " WHERE uuid = ?")) {
            statement.setString(1, id.toString());
            try (ResultSet row = statement.executeQuery()) {
                if (row.next()) {
                    unlocked = row.getInt(1);
                    coins = row.getInt(2);
                }
            }
        }
        try (PreparedStatement statement = c.prepareStatement("SELECT vault, items FROM " + vaults + " WHERE uuid = ? AND items > 0")) {
            statement.setString(1, id.toString());
            try (ResultSet row = statement.executeQuery()) {
                while (row.next()) used.put(row.getInt(1), row.getInt(2));
            }
        }
        PlayerData data = cache.computeIfAbsent(id, PlayerData::new);
        data.refresh(unlocked, coins, used);
        return data;
    }

    private void ensurePlayer(Connection c, UUID id) throws SQLException {
        update(c, "INSERT IGNORE INTO " + players + " (uuid) VALUES (?)", id.toString());
    }

    private CompletableFuture<Void> change(PlayerData data, String assignment, Object value) {
        return submit(c -> {
            ensurePlayer(c, data.owner);
            update(c, "UPDATE " + players + " SET " + assignment + " WHERE uuid = ?", value, data.owner.toString());
            reload(c, data);
            return null;
        });
    }

    /** The change itself is done by now, so failing to read it back must not look like a failure. */
    private void reload(Connection c, PlayerData data) {
        try {
            PlayerData fresh = refresh(c, data.owner);
            if (fresh != data) {
                data.setUnlocked(fresh.getUnlocked());
                data.setCoins(fresh.getCoins());
            }
        } catch (SQLException e) {
            disconnect();
        }
    }

    @Override
    public CompletableFuture<Void> raiseUnlocked(PlayerData data, int count) {
        return change(data, "unlocked = GREATEST(unlocked, ?)", count);
    }

    @Override
    public CompletableFuture<Void> setUnlocked(PlayerData data, int count) {
        return change(data, "unlocked = ?", Math.max(1, count));
    }

    @Override
    public CompletableFuture<Void> setCoins(PlayerData data, int coins) {
        return change(data, "coins = ?", Math.max(0, coins));
    }

    @Override
    public CompletableFuture<Void> addCoins(PlayerData data, int amount) {
        return change(data, "coins = LEAST(2147483647, GREATEST(0, CAST(coins AS SIGNED) + ?))", amount);
    }

    @Override
    public CompletableFuture<Boolean> buyWithCoins(PlayerData data, int vault, int price) {
        return submit(c -> {
            boolean bought = update(c, "UPDATE " + players + " SET coins = coins - ?, unlocked = ? "
                    + "WHERE uuid = ? AND coins >= ? AND unlocked < ?", price, vault, data.owner.toString(), price, vault) == 1;
            reload(c, data);
            return bought;
        });
    }

    // ---- Vaults ----

    @Override
    public CompletableFuture<Boolean> beginEdit(PlayerData data, int vault) {
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        Lock lock = new Lock(data.owner, vault, UUID.randomUUID().toString());
        attempt(data, lock, System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(config.waitMillis), result);
        return result;
    }

    private void attempt(PlayerData data, Lock lock, long deadline, CompletableFuture<Boolean> result) {
        submit(c -> {
            String key = key(lock.owner, lock.vault);
            Lock previous = locks.get(key);
            if (previous != null) {
                if (!previous.ending) return false; // open on this server
                flush(previous); // an earlier save is still waiting for the database
                if (locks.containsKey(key)) throw new SQLException("Earlier changes to this vault are not saved yet");
            }
            long started = System.nanoTime();
            update(c, "INSERT IGNORE INTO " + vaults + " (uuid, vault) VALUES (?, ?)", lock.owner.toString(), lock.vault);
            // The database's clock is used everywhere, because the servers' clocks may differ.
            if (update(c, "UPDATE " + vaults + " SET lock_token = ?, lock_until = UNIX_TIMESTAMP() + ? "
                            + "WHERE uuid = ? AND vault = ? AND (lock_token IS NULL OR lock_until < UNIX_TIMESTAMP())",
                    lock.token, config.lockSeconds, lock.owner.toString(), lock.vault) == 0) return false;
            try (PreparedStatement statement = c.prepareStatement("SELECT data FROM " + vaults + " WHERE uuid = ? AND vault = ?")) {
                statement.setString(1, lock.owner.toString());
                statement.setInt(2, lock.vault);
                try (ResultSet row = statement.executeQuery()) {
                    byte[] bytes = row.next() ? row.getBytes(1) : null;
                    data.setVault(lock.vault, bytes == null ? Collections.<StoredItem>emptyList()
                            : PlayerData.decode(lock.owner, bytes).getVault(lock.vault));
                }
            }
            lock.renewed = started;
            locks.put(key, lock);
            return true;
        }).whenComplete((locked, error) -> {
            if (error != null) {
                if (error instanceof IOException) {
                    logger.log(Level.SEVERE, "Vault " + lock.vault + " of " + lock.owner + " is damaged in the database. It was not changed.", error);
                }
                result.completeExceptionally(error);
            } else if (locked || System.nanoTime() > deadline) {
                result.complete(locked);
            } else {
                // Usually the player just switched servers and the other one is about to finish saving.
                try {
                    db.schedule(() -> attempt(data, lock, deadline, result), 250, TimeUnit.MILLISECONDS);
                } catch (RejectedExecutionException e) {
                    result.completeExceptionally(e);
                }
            }
        });
    }

    @Override
    public boolean mayEdit(PlayerData data, int vault) {
        Lock lock = locks.get(key(data.owner, vault));
        return lock != null && System.nanoTime() - lock.renewed < TimeUnit.SECONDS.toNanos(config.lockSeconds) * 3 / 4;
    }

    @Override
    public void saveVault(PlayerData data, int vault) {
        List<StoredItem> items = data.getVault(vault);
        if (!locks.containsKey(key(data.owner, vault))) {
            keepConflict(data.owner, vault, items);
            return;
        }
        onLock(data, vault, lock -> lock.unsaved = items);
    }

    @Override
    public void endEdit(PlayerData data, int vault) {
        onLock(data, vault, lock -> lock.ending = true);
    }

    private void onLock(PlayerData data, int vault, java.util.function.Consumer<Lock> change) {
        Lock lock = locks.get(key(data.owner, vault));
        if (lock == null) return;
        try {
            db.execute(() -> {
                change.accept(lock);
                flush(lock);
            });
        } catch (RejectedExecutionException e) {
            logger.severe("Vault " + vault + " of " + data.owner + " was changed after shutdown.");
        }
    }

    private void keepConflict(UUID owner, int vault, List<StoredItem> items) {
        Lock lost = new Lock(owner, vault, UUID.randomUUID().toString());
        lost.unsaved = items;
        try {
            Path file = conflictFile(lost);
            AtomicFile.write(file, encode(lost));
            logger.severe("Vault " + vault + " of " + owner + " was taken over by another server while this one could not reach "
                    + "MySQL. The contents from this server were not saved; they are in " + file);
        } catch (IOException e) {
            logger.log(Level.SEVERE, "Could not keep the contents of vault " + vault + " of " + owner, e);
        }
    }

    /** Writes and/or releases one vault. Whatever fails is tried again by {@link #maintain}. */
    private void flush(Lock lock) {
        if (lock.unsaved == null && !lock.ending) return;
        try {
            byte[] bytes = lock.unsaved == null ? null : encode(lock);
            if (!query(c -> store(c, lock, bytes))) {
                locks.remove(key(lock.owner, lock.vault), lock);
                if (bytes != null) keepConflict(lock.owner, lock.vault, lock.unsaved);
            } else if (lock.ending) {
                locks.remove(key(lock.owner, lock.vault), lock);
            }
            lock.unsaved = null;
            Files.deleteIfExists(recoveryFile(lock));
        } catch (SQLException e) {
            writeRecoveryFile(lock);
        } catch (IOException e) {
            logger.log(Level.SEVERE, "Could not write a recovery file", e);
        }
    }

    /** @return false if this server no longer holds the lock */
    private boolean store(Connection c, Lock lock, byte[] bytes) throws SQLException {
        String id = lock.owner.toString();
        String release = lock.ending ? ", lock_token = NULL, saved_token = ?" : ", lock_token = ?";
        String where = " WHERE uuid = ? AND vault = ? AND lock_token = ?";
        int rows = bytes == null
                ? update(c, "UPDATE " + vaults + " SET lock_until = lock_until" + release + where, lock.token, id, lock.vault, lock.token)
                : update(c, "UPDATE " + vaults + " SET data = ?, items = ?" + release + where,
                        bytes, lock.unsaved.size(), lock.token, id, lock.vault, lock.token);
        if (rows > 0) return true;
        // The connection may have dropped after an earlier attempt had already succeeded.
        try (PreparedStatement statement = c.prepareStatement("SELECT 1 FROM " + vaults + " WHERE uuid = ? AND vault = ? AND saved_token = ?")) {
            statement.setString(1, id);
            statement.setInt(2, lock.vault);
            statement.setString(3, lock.token);
            try (ResultSet row = statement.executeQuery()) {
                return row.next();
            }
        }
    }

    private static byte[] encode(Lock lock) throws IOException {
        PlayerData data = new PlayerData(lock.owner);
        data.setVault(lock.vault, lock.unsaved);
        return data.encode();
    }

    // ---- Recovery ----

    private Path recoveryFile(Lock lock) {
        return recovery.resolve(lock.owner + "_" + lock.vault + "_" + lock.token + ".dat");
    }

    private Path conflictFile(Lock lock) {
        return recovery.resolve(lock.owner + "_" + lock.vault + "_" + lock.token + ".conflict");
    }

    private void writeRecoveryFile(Lock lock) {
        if (lock.unsaved == null) return;
        try {
            AtomicFile.write(recoveryFile(lock), encode(lock));
        } catch (IOException e) {
            logger.log(Level.SEVERE, "Could not write a recovery file for vault " + lock.vault + " of " + lock.owner, e);
        }
    }

    /** Sends contents left over from a previous run. The old token still protects newer contents. */
    private void recover() throws IOException {
        if (!Files.isDirectory(recovery)) return;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(recovery, "*.dat")) {
            for (Path file : files) {
                String[] parts = file.getFileName().toString().replace(".dat", "").split("_");
                if (parts.length != 3 || isLive(parts[2])) continue;
                Lock lock;
                try {
                    lock = new Lock(UUID.fromString(parts[0]), Integer.parseInt(parts[1]), parts[2]);
                    lock.unsaved = PlayerData.decode(lock.owner, Files.readAllBytes(file)).getVault(lock.vault);
                } catch (IOException | IllegalArgumentException e) {
                    logger.log(Level.SEVERE, "Unreadable recovery file " + file, e);
                    continue;
                }
                lock.ending = true;
                try {
                    byte[] bytes = encode(lock);
                    if (query(c -> store(c, lock, bytes))) {
                        Files.delete(file);
                        logger.info("Recovered vault " + lock.vault + " of " + lock.owner + ".");
                    } else {
                        Files.move(file, conflictFile(lock), StandardCopyOption.REPLACE_EXISTING);
                        logger.severe("Vault " + lock.vault + " of " + lock.owner + " was changed by another server since. "
                                + "The unsaved contents from this server are in " + conflictFile(lock));
                    }
                } catch (SQLException e) {
                    return; // still down; the files stay for the next attempt
                }
            }
        }
        recovered = true;
    }

    private boolean isLive(String token) {
        for (Lock lock : locks.values()) if (lock.token.equals(token)) return true;
        return false;
    }

    // ---- Maintenance ----

    private void maintain() {
        try {
            query(c -> null);
            if (!recovered) recover();
            for (Lock lock : locks.values()) {
                long started = System.nanoTime();
                boolean held = query(c -> update(c, "UPDATE " + vaults + " SET lock_until = UNIX_TIMESTAMP() + ? "
                                + "WHERE uuid = ? AND vault = ? AND lock_token = ?",
                        config.lockSeconds, lock.owner.toString(), lock.vault, lock.token) > 0);
                if (held) lock.renewed = started;
                flush(lock);
            }
        } catch (SQLException e) {
            // Reported by query(). Vaults close themselves when their locks are about to run out.
        } catch (IOException | RuntimeException e) {
            logger.log(Level.SEVERE, "Unexpected storage error", e);
        }
    }

    private void refreshOnline() {
        for (UUID id : cache.keySet()) {
            try {
                if (online.contains(id)) query(c -> refresh(c, id));
                else cache.remove(id);
            } catch (SQLException | IOException e) {
                return;
            }
        }
    }

    // ---- Import ----

    /**
     * Copies one player from file storage. Vaults that already have contents in the database are
     * not touched. @return the vault numbers that were skipped because of that
     */
    CompletableFuture<List<Integer>> importPlayer(PlayerData local, String name) {
        return submit(c -> {
            List<Integer> skipped = new java.util.ArrayList<>();
            String id = local.owner.toString();
            c.setAutoCommit(false);
            try {
                ensurePlayer(c, local.owner);
                update(c, "UPDATE " + players + " SET unlocked = GREATEST(unlocked, ?), coins = GREATEST(coins, ?), "
                        + "name = IF(name = '', ?, name) WHERE uuid = ?", local.getUnlocked(), local.getCoins(), name == null ? "" : name, id);
                for (Map.Entry<Integer, List<StoredItem>> vault : local.getVaults().entrySet()) {
                    PlayerData single = new PlayerData(local.owner);
                    single.setVault(vault.getKey(), vault.getValue());
                    update(c, "INSERT IGNORE INTO " + vaults + " (uuid, vault) VALUES (?, ?)", id, vault.getKey());
                    if (update(c, "UPDATE " + vaults + " SET data = ?, items = ? WHERE uuid = ? AND vault = ? AND items = 0 AND lock_token IS NULL",
                            single.encode(), vault.getValue().size(), id, vault.getKey()) == 0) skipped.add(vault.getKey());
                }
                c.commit();
            } catch (SQLException | IOException | RuntimeException e) {
                disconnect(); // rolls back
                throw e;
            }
            c.setAutoCommit(true);
            return skipped;
        });
    }

    @Override
    public void close() {
        closing = true;
        db.shutdown(); // queued work still runs
        try {
            if (!db.awaitTermination(30, TimeUnit.SECONDS)) logger.severe("Timed out while saving vaults to MySQL!");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        for (Lock lock : locks.values()) {
            if (lock.unsaved != null) logger.severe("Vault " + lock.vault + " of " + lock.owner + " will be sent to MySQL on the next start.");
        }
        disconnect();
    }

    private static String key(UUID owner, int vault) {
        return owner + ":" + vault;
    }
}
