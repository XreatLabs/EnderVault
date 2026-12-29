package com.plugin.endervaults;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Path;
import java.util.UUID;

import static org.junit.Assert.*;

public class NameIndexTest {

    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void followsRenamesAcrossRestarts() throws Exception {
        Path file = temp.getRoot().toPath().resolve("names.tsv");
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        NameIndex names = new NameIndex(file);
        names.seen(a, "Alice");
        names.seen(b, "Bob");
        names.seen(a, "Alicia");
        names.seen(b, "Alice"); // takes over the freed name
        names.flush();

        NameIndex again = new NameIndex(file);
        again.load();
        assertEquals(a, again.find("ALICIA"));
        assertEquals(b, again.find("alice"));
        assertNull(again.find("Bob"));
    }
}
