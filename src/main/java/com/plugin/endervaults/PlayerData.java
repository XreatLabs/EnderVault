package com.plugin.endervaults;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** Everything stored for one player. Thread-safe. */
final class PlayerData {

    private static final int MAGIC = 0x45564C54; // "EVLT"
    private static final int FORMAT = 1;

    final UUID owner;
    private int unlocked = 1;
    private int coins;
    private final Map<Integer, List<StoredItem>> vaults = new TreeMap<>();
    /** Used slots per vault, when only those were loaded and not the items. */
    private Map<Integer, Integer> summary;

    PlayerData(UUID owner) {
        this.owner = owner;
    }

    synchronized int getUnlocked() {
        return unlocked;
    }

    synchronized void setUnlocked(int unlocked) {
        this.unlocked = Math.max(1, unlocked);
    }

    synchronized int getCoins() {
        return coins;
    }

    synchronized void setCoins(int coins) {
        this.coins = Math.max(0, coins);
    }

    synchronized void addCoins(int amount) {
        coins = (int) Math.max(0, Math.min(Integer.MAX_VALUE, (long) coins + amount));
    }

    synchronized boolean takeCoins(int amount) {
        if (amount < 0 || coins < amount) return false;
        coins -= amount;
        return true;
    }

    synchronized void refresh(int unlocked, int coins, Map<Integer, Integer> usedSlots) {
        setUnlocked(unlocked);
        setCoins(coins);
        summary = new HashMap<>(usedSlots);
    }

    synchronized int usedSlots(int number) {
        if (summary == null) return getVault(number).size();
        Integer used = summary.get(number);
        return used == null ? 0 : used;
    }

    synchronized List<StoredItem> getVault(int number) {
        List<StoredItem> items = vaults.get(number);
        return items == null ? Collections.<StoredItem>emptyList() : items;
    }

    synchronized Map<Integer, List<StoredItem>> getVaults() {
        return new TreeMap<>(vaults);
    }

    /** @return false if nothing changed */
    synchronized boolean setVault(int number, List<StoredItem> items) {
        if (summary != null) summary.put(number, items.size());
        if (getVault(number).equals(items)) return false;
        if (items.isEmpty()) vaults.remove(number);
        else vaults.put(number, Collections.unmodifiableList(new ArrayList<>(items)));
        return true;
    }

    synchronized byte[] encode() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(bytes))) {
            out.writeInt(MAGIC);
            out.writeInt(FORMAT);
            out.writeInt(unlocked);
            out.writeInt(coins);
            out.writeInt(vaults.size());
            for (Map.Entry<Integer, List<StoredItem>> vault : vaults.entrySet()) {
                out.writeInt(vault.getKey());
                out.writeInt(vault.getValue().size());
                for (StoredItem item : vault.getValue()) {
                    out.writeInt(item.slot);
                    out.writeInt(item.data.length);
                    out.write(item.data);
                }
            }
        }
        return bytes.toByteArray();
    }

    static PlayerData decode(UUID owner, byte[] bytes) throws IOException {
        PlayerData data = new PlayerData(owner);
        try (DataInputStream in = new DataInputStream(new GZIPInputStream(new ByteArrayInputStream(bytes)))) {
            if (in.readInt() != MAGIC) throw new IOException("Not an EnderVaults file");
            int format = in.readInt();
            if (format != FORMAT) throw new IOException("Unsupported file format " + format);
            data.unlocked = in.readInt();
            data.coins = in.readInt();
            for (int v = in.readInt(); v > 0; v--) {
                int number = in.readInt();
                List<StoredItem> items = new ArrayList<>();
                for (int i = in.readInt(); i > 0; i--) {
                    int slot = in.readInt();
                    byte[] item = new byte[in.readInt()];
                    in.readFully(item);
                    items.add(new StoredItem(slot, item));
                }
                data.vaults.put(number, Collections.unmodifiableList(items));
            }
            // Reading to the end makes GZIP verify its checksum.
            if (in.read() != -1) throw new IOException("Unexpected data at end of file");
        }
        return data;
    }
}
