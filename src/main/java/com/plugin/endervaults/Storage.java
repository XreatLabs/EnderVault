package com.plugin.endervaults;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Where player data lives. Futures may complete on any thread, and complete exceptionally when
 * the storage cannot be read or written; callers must then assume that nothing happened.
 */
interface Storage {

    void joined(UUID id, String name);

    void left(UUID id);

    /** Loads up-to-date data. */
    CompletableFuture<PlayerData> load(UUID id);

    /** @return possibly slightly outdated data if it is in memory, otherwise null */
    PlayerData cached(UUID id);

    /** Finds a player who has joined before. Completes with null if there is none. */
    CompletableFuture<UUID> find(String name);

    /**
     * Reserves a vault for editing and refreshes its contents in {@code data}.
     * Completes with false if it is being edited elsewhere. When it completes with true,
     * {@link #endEdit} must be called eventually.
     */
    CompletableFuture<Boolean> beginEdit(PlayerData data, int vault);

    /** @return false once the reservation can no longer be guaranteed; editing must stop */
    boolean mayEdit(PlayerData data, int vault);

    /** Writes the vault's current contents in the background, retrying until it succeeds. */
    void saveVault(PlayerData data, int vault);

    /** Releases the vault after any outstanding save. */
    void endEdit(PlayerData data, int vault);

    /** Makes sure at least this many vaults are unlocked. */
    CompletableFuture<Void> raiseUnlocked(PlayerData data, int vaults);

    CompletableFuture<Void> setUnlocked(PlayerData data, int vaults);

    CompletableFuture<Void> setCoins(PlayerData data, int coins);

    /** Adds coins, or removes them if negative. Never goes below zero. */
    CompletableFuture<Void> addCoins(PlayerData data, int amount);

    /** Takes the coins and unlocks the vault together. Completes with false if there are too few coins. */
    CompletableFuture<Boolean> buyWithCoins(PlayerData data, int vault, int price);

    /** Writes everything that is outstanding. Blocks. */
    void close();
}
