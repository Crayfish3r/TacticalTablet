package com.makar.utopia.persistence;

import com.makar.utopia.Utopia;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

/** Synchronous, same-directory publication. Never fall back to a non-atomic copy. */
public final class DurableFiles {
    private static boolean warned;

    private DurableFiles() {}

    public static void write(Path destination, byte[] bytes) throws IOException {
        Files.createDirectories(destination.getParent());
        Path tmp = Files.createTempFile(destination.getParent(), destination.getFileName()+"-", ".tmp");
        try {
            Files.write(tmp, bytes);
            publish(tmp, destination);
        } finally {
            cleanup(tmp);
        }
    }

    public static void archive(Path source, Path destination) throws IOException {
        Path tmp = Files.createTempFile(destination.getParent(), "rejected-", ".tmp");
        try {
            Files.copy(source, tmp, StandardCopyOption.REPLACE_EXISTING);
            publish(tmp, destination);
        } finally {
            cleanup(tmp);
        }
    }

    public static void publish(Path tmp, Path destination) throws IOException {
        try (FileChannel output = FileChannel.open(tmp, StandardOpenOption.WRITE)) {
            output.force(true);
        }
        Files.move(tmp, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        // The rename is visible. Reporting rollback here could replay an already committed debit.
        // Some providers (notably Windows) do not expose directory fsync to Java.
        try (FileChannel dir = FileChannel.open(destination.getParent(), StandardOpenOption.READ)) {
            dir.force(true);
        } catch (IOException | RuntimeException ex) {
            if (!warned) {
                warned = true;
                Utopia.LOGGER.warn("Directory sync unavailable at {}. Renames may not survive power loss",
                        destination.getParent(), ex);
            }
        }
    }

    public static void cleanup(Path tmp) {
        try {
            Files.deleteIfExists(tmp);
        } catch (IOException | RuntimeException ex) {
            Utopia.LOGGER.warn("Cannot remove temporary file {}", tmp, ex);
        }
    }
}
