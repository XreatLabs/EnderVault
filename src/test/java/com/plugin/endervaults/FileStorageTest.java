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

public class FileStorageTest {

    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private final UUID id = UUID.randomUUID();

    private FileStorage store() {
        Logger logger = Logger.getAnonymousLogger();
        logger.setLevel(Level.OFF);
        return new FileStorage(temp.getRoot().toPath(), new NameIndex(temp.getRoot().toPath().resolve("names.tsv")), logger, any -> false);
    }

    @Test
    public void roundTrip() throws Exception {
        List<StoredItem> items = Arrays.asList(new StoredItem(0, new byte[]{1, 2}), new StoredItem(53, new byte[0]));
        FileStorage first = store();
        PlayerData data = first.load(id).get();
        first.setUnlocked(data, 4);
        first.setCoins(data, 15);
        assertFalse(first.buyWithCoins(data, 5, 16).get());
        assertTrue(first.buyWithCoins(data, 5, 3).get());
        assertTrue(data.setVault(3, items));
        assertFalse(data.setVault(3, items));
        first.saveVault(data, 3);
        first.close();

        FileStorage second = store();
        PlayerData loaded = second.load(id).get();
        assertEquals(5, loaded.getUnlocked());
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

        FileStorage store = store();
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
