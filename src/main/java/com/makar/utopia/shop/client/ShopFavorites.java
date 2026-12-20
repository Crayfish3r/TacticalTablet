package com.makar.utopia.shop.client;

import java.io.IOException;
import java.nio.file.*;
import java.security.*;
import java.util.*;

import static java.nio.charset.StandardCharsets.UTF_8;

final class ShopFavorites {
    private static final int LIMIT = 256;
    private static final System.Logger LOG = System.getLogger(ShopFavorites.class.getName());
    private final Path file;
    private Set<String> keys = Set.of();

    ShopFavorites(Path directory, String profile, String server) {
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest((profile+"\0"+server).getBytes(UTF_8));
            file = directory.resolve(HexFormat.of().formatHex(digest)+".txt");
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
        try (var input = Files.newInputStream(file)) {
            byte[] data = input.readNBytes(131073);
            if (data.length > 131072) throw new IOException("Oversized shop preferences");
            var lines = new String(data,UTF_8).lines().toList();
            if (lines.size()>LIMIT || !lines.stream().allMatch(ShopFavorites::valid)
                    || new HashSet<>(lines).size()!=lines.size())
                throw new IOException("Invalid shop preferences");
            keys = Set.copyOf(lines);
        } catch (NoSuchFileException firstVisit) {
            // Create only on the first change.
        } catch (IOException | SecurityException error) {
            LOG.log(System.Logger.Level.WARNING,"Cannot read shop favorites, using empty list",error);
        }
    }

    private static boolean valid(String key) {
        return key.length()<=510 && key.matches("[A-Z_]+\\|[a-z0-9_.-]+:[a-z0-9_./-]+\\|[a-z0-9_./:-]*\\|(used|pack[1-9][0-9]*)");
    }

    Set<String> keys() { return keys; }
    enum Result { SAVED, FULL, FAILED }

    Result toggle(String key) {
        if (!valid(key)) return Result.FAILED;
        var next = new TreeSet<>(keys);
        if (!next.remove(key)) next.add(key);
        if (next.size()>LIMIT) return Result.FULL;
        try {
            Files.createDirectories(file.getParent());
            Path temp = Files.createTempFile(file.getParent(),"favorites-", ".tmp");
            try {
                Files.write(temp,next,UTF_8);
                try {
                    Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException unsupported) {
                    Files.move(temp,file,StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temp);
            }
            keys = Set.copyOf(next);
            return Result.SAVED;
        } catch (IOException | SecurityException error) {
            LOG.log(System.Logger.Level.WARNING,"Cannot save shop favorites",error);
            return Result.FAILED;
        }
    }
}
