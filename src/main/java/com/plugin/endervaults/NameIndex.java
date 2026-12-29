package com.plugin.endervaults;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Remembers who has joined, so admin commands find offline players without asking Mojang. Thread-safe. */
final class NameIndex {

    private final Path file;
    private final Map<UUID, String> names = new HashMap<>();
    private final Map<String, UUID> ids = new HashMap<>();
    private boolean dirty;

    NameIndex(Path file) {
        this.file = file;
    }

    synchronized void load() throws IOException {
        if (!Files.exists(file)) return;
        for (String line : new String(Files.readAllBytes(file), StandardCharsets.UTF_8).split("\n")) {
            String[] parts = line.trim().split("\t", 2);
            try {
                if (parts.length == 2) seen(UUID.fromString(parts[0]), parts[1]);
            } catch (IllegalArgumentException e) {
                // Damaged line: that player is added again when they next join.
            }
        }
        dirty = false;
    }

    synchronized void seen(UUID id, String name) {
        String old = names.put(id, name);
        if (old != null && !old.equals(name)) ids.remove(old.toLowerCase(Locale.ROOT), id);
        UUID previous = ids.put(name.toLowerCase(Locale.ROOT), id);
        if (!name.equals(old) || !id.equals(previous)) dirty = true;
    }

    synchronized UUID find(String name) {
        return ids.get(name.toLowerCase(Locale.ROOT));
    }

    synchronized String nameOf(UUID id) {
        return names.get(id);
    }

    synchronized void flush() throws IOException {
        if (!dirty) return;
        StringBuilder text = new StringBuilder();
        for (Map.Entry<UUID, String> entry : names.entrySet()) {
            text.append(entry.getKey()).append('\t').append(entry.getValue()).append('\n');
        }
        AtomicFile.write(file, text.toString().getBytes(StandardCharsets.UTF_8));
        dirty = false;
    }
}
