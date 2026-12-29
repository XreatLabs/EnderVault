package com.plugin.endervaults;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.logging.Level;
import java.util.logging.Logger;

import static org.junit.Assert.*;

public class PlayerStoreTest {

    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private final UUID id = UUID.randomUUID();

    private PlayerStore store() {
        Logger logger = Logger.getAnonymousLogger();
        logger.setLevel(Level.OFF);
        return new PlayerStore(temp.getRoot().toPath(), logger, any -> false);
    }

    @Test
    public void roundTrip() throws Exception {
        List<StoredItem> items = Arrays.asList(new StoredItem(0, new byte[]{1, 2}), new StoredItem(53, new byte[0]));
        PlayerStore first = store();
        PlayerData data = first.load(id).get();
        data.setUnlocked(4);
        data.setCoins(12);
        assertTrue(data.setVault(3, items));
        assertFalse(data.setVault(3, items));
        first.save(data);
        first.close();

        PlayerStore second = store();
        PlayerData loaded = second.load(id).get();
        assertEquals(4, loaded.getUnlocked());
        assertEquals(12, loaded.getCoins());
        assertEquals(items, loaded.getVault(3));
        assertEquals(Collections.emptyList(), loaded.getVault(2));
        second.close();
    }

    @Test
    public void damagedFileIsReportedAndNotOverwritten() throws Exception {
        PlayerData data = new PlayerData(id);
        data.setVault(2, Collections.singletonList(new StoredItem(1, new byte[500])));
        byte[] bytes = data.encode();
        byte[] damaged = Arrays.copyOf(bytes, bytes.length - 6);
        Path file = temp.getRoot().toPath().resolve(id + ".dat");
        Files.write(file, damaged);

        PlayerStore store = store();
        try {
            store.load(id).get();
            fail("damaged file was accepted");
        } catch (ExecutionException e) {
            assertTrue(e.getCause() instanceof IOException);
        }
        assertNull(store.cached(id));
        store.close();
        assertArrayEquals(damaged, Files.readAllBytes(file));
    }
}
