package com.plugin.endervaults;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Copies file storage into MySQL. Safe to repeat: a file is renamed once it is completely imported. */
final class FileImport {

    private final Path folder;
    private final NameIndex names;
    private final MySqlStorage target;
    private final Logger logger;

    FileImport(Path folder, NameIndex names, MySqlStorage target, Logger logger) {
        this.folder = folder;
        this.names = names;
        this.target = target;
        this.logger = logger;
    }

    void run(Consumer<String> report) {
        int imported = 0, partial = 0, failed = 0;
        if (Files.isDirectory(folder)) {
            try (DirectoryStream<Path> files = Files.newDirectoryStream(folder, "*.dat")) {
                for (Path file : files) {
                    try {
                        UUID id = UUID.fromString(file.getFileName().toString().replace(".dat", ""));
                        List<Integer> skipped = target.importPlayer(PlayerData.decode(id, Files.readAllBytes(file)), names.nameOf(id)).get();
                        if (skipped.isEmpty()) {
                            Files.move(file, file.resolveSibling(file.getFileName() + ".imported"));
                            imported++;
                        } else {
                            logger.warning("Vaults " + skipped + " of " + id + " already have contents in MySQL and were not imported.");
                            partial++;
                        }
                    } catch (IOException | ExecutionException | IllegalArgumentException e) {
                        logger.log(Level.SEVERE, "Could not import " + file, e);
                        failed++;
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            } catch (IOException e) {
                logger.log(Level.SEVERE, "Could not list " + folder, e);
                failed++;
            }
        }
        report.accept("Import finished: " + imported + " players imported, " + partial + " skipped in part, " + failed + " failed."
                + (partial + failed > 0 ? " See the console; those files were kept." : ""));
    }
}
