package com.makar.utopia.persistence.player;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.Arrays;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** Offline file primitives. Caller owns both the world and Foundation locks. */
final class BackupArchiveFiles {
    private BackupArchiveFiles() {}
    static void directory(Path path) throws IOException {
        if (!Files.isDirectory(path,LinkOption.NOFOLLOW_LINKS) || !path.toRealPath().equals(path))
            throw new IOException("Unsafe directory: "+path);
    }
    static void forceDirectory(Path path) throws IOException {
        directory(path);
        try (var channel=FileChannel.open(path,StandardOpenOption.READ)) { channel.force(true); }
        catch (IOException|RuntimeException ex) { throw new IOException("Archive requires directory fsync: "+path,ex); }
    }
    static void ensureDirectory(Path path) throws IOException {
        forceDirectory(path.getParent());
        if (Files.notExists(path,LinkOption.NOFOLLOW_LINKS)) Files.createDirectory(path);
        forceDirectory(path); forceDirectory(path.getParent());
    }
    static byte[] read(Path path,int limit) throws IOException {
        if (!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)) throw new IOException("Unsafe file: "+path);
        try (var in=Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS)) {
            byte[] data=in.readNBytes(limit+1);
            if(data.length>limit)throw new IOException("Oversized backup: "+path);
            return data;
        }
    }
    static byte[] readGzip(Path archive,int limit) throws IOException {
        if (!Files.isRegularFile(archive,LinkOption.NOFOLLOW_LINKS)) throw new IOException("Unsafe archive: "+archive);
        try (var in=new GZIPInputStream(Files.newInputStream(archive,LinkOption.NOFOLLOW_LINKS))) {
            byte[] actual=in.readNBytes(limit+1);
            if(actual.length>limit)throw new IOException("Oversized archive: "+archive);
            return actual;
        }
    }
    private static void verify(Path archive,byte[] expected,int limit) throws IOException {
        if(!Arrays.equals(readGzip(archive,limit),expected))throw new IOException("Archive differs from source: "+archive);
    }
    private static void forceFile(Path file) throws IOException {
        try (var channel=FileChannel.open(file,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS)) {channel.force(true);}
    }
    /** Never unlink until a separately readable, verified, forced gzip is published.
     * If interruption leaves both copies, the next run verifies and reuses the gzip. */
    static long archive(Path source,Path destination,byte[] expected,int limit) throws IOException {
        forceDirectory(source.getParent()); forceDirectory(destination.getParent());
        if (!Arrays.equals(read(source,limit),expected)) throw new IOException("Backup changed: "+source);
        if (Files.notExists(destination,LinkOption.NOFOLLOW_LINKS)) {
            Path tmp=Files.createTempFile(destination.getParent(),".backup-archive-",".tmp");
            try {
                try (var out=new GZIPOutputStream(Files.newOutputStream(tmp))) {out.write(expected);}
                forceFile(tmp); verify(tmp,expected,limit);
                if (!Files.notExists(destination,LinkOption.NOFOLLOW_LINKS)) throw new IOException("Archive destination changed");
                Files.move(tmp,destination,StandardCopyOption.ATOMIC_MOVE);
            } finally {Files.deleteIfExists(tmp);}
        }
        verify(destination,expected,limit); forceFile(destination); forceDirectory(destination.getParent());
        long compressed=Files.size(destination);
        if (!Arrays.equals(read(source,limit),expected)) throw new IOException("Backup changed before archive cleanup: "+source);
        Files.delete(source); forceDirectory(source.getParent());
        return compressed;
    }
}
