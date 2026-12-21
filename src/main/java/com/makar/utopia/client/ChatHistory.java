package com.makar.utopia.client;

import com.makar.utopia.Utopia;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Client-only archive. One validated, single-line UTF-8 record per confirmed message. */
final class ChatHistory {
    static final int CONTACTS=128, PER_CONTACT=60;
    private static final int BYTES=2*1024*1024;
    private static final ExecutorService IO=Executors.newSingleThreadExecutor(task->{
        var thread=new Thread(task,"Utopia local messages");
        thread.setDaemon(true);
        return thread;
    });
    private static CompletableFuture<Boolean> saving=CompletableFuture.completedFuture(true);
    private final Path file;
    private final LinkedHashMap<UUID,ArrayDeque<Entry>> threads=new LinkedHashMap<>();
    private final Set<UUID> ids=new HashSet<>();
    private boolean dirty,disabled,saveFailed;
    private CompletableFuture<Boolean> writeResult;
    private long nextFlush;

    record Entry(UUID peer,String name,UUID id,long time,boolean mine,boolean unread,String text) {
        Entry {
            if (time<=0 || mine && unread || !valid(name,32) || !valid(text,180))
                throw new IllegalArgumentException("Invalid local message");
        }
        private static boolean valid(String text,int max) {
            return !text.isBlank() && text.length()<=max && text.chars().noneMatch(c->Character.isISOControl(c) || c==167);
        }
        Entry seen() { return unread?new Entry(peer,name,id,time,mine,false,text):this; }
        byte[] line() {
            return (peer+"\t"+name+"\t"+id+"\t"+time+"\t"+(mine?"S":unread?"U":"R")+"\t"+text+"\n").getBytes(UTF_8);
        }
    }

    private static String hash(String scope) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(scope.getBytes(UTF_8)));
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    ChatHistory(Path directory,String scope) {
        file=scope==null?null:directory.resolve(hash(scope)+".txt");
        if (file==null) return;
        // A fast reconnect must observe the previous close. Read only once at login.
        saving.join();
        try (var input=Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS)) {
            byte[] data=input.readNBytes(BYTES+1);
            if (data.length>BYTES) throw new IOException("History size limit");
            String content=UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString();
            if (!content.startsWith(header(file)) || !content.endsWith("\n")) throw new IOException("Invalid history header");
            int start=header(file).length();
            while (start<content.length()) {
                int end=content.indexOf('\n',start);
                if (end-start>340 || end<=start) throw new IOException("Invalid history line");
                var f=content.substring(start,end).split("\t",6);
                if (f.length!=6 || !Set.of("R","U","S").contains(f[4])) throw new IOException("Invalid history fields");
                var entry=new Entry(UUID.fromString(f[0]),f[1],UUID.fromString(f[2]),Long.parseLong(f[3]),
                        "S".equals(f[4]),"U".equals(f[4]),f[5]);
                var thread=threads.remove(entry.peer);
                if (thread==null) thread=new ArrayDeque<>();
                threads.put(entry.peer,thread);
                if (threads.size()>CONTACTS || thread.size()>=PER_CONTACT || !ids.add(entry.id))
                    throw new IOException("History bounds or duplicate ID");
                thread.addLast(entry);
                start=end+1;
            }
        } catch (NoSuchFileException firstVisit) {
            // No file until there are messages.
        } catch (IOException | RuntimeException error) {
            threads.clear();
            ids.clear();
            disabled=true; // Never replace an unreadable archive.
            Utopia.LOGGER.warn("Local message history unavailable ({})",error.getClass().getSimpleName());
        }
    }

    private static String header(Path file) { return "UTOPIA-CHAT-1 "+file.getFileName()+"\n"; }
    boolean temporary() { return disabled || file==null || saveFailed; }
    Set<UUID> peers() { return Collections.unmodifiableSet(threads.keySet()); }
    Collection<Entry> entries(UUID peer) {
        var thread=threads.get(peer);
        return thread==null?List.of():Collections.unmodifiableCollection(thread);
    }
    String name(UUID peer) {
        var thread=threads.get(peer);
        return thread==null?"":thread.getLast().name;
    }
    boolean add(Entry entry) {
        if (!ids.add(entry.id)) return false;
        var thread=threads.remove(entry.peer);
        if (thread==null) {
            if (threads.size()>=CONTACTS) threads.remove(threads.keySet().iterator().next()).forEach(old->ids.remove(old.id));
            thread=new ArrayDeque<>();
        }
        if (thread.size()>=PER_CONTACT) ids.remove(thread.removeFirst().id);
        thread.addLast(entry);
        threads.put(entry.peer,thread);
        dirty=true;
        return true;
    }
    void read(UUID peer) {
        var thread=threads.get(peer);
        if (thread==null || thread.stream().noneMatch(Entry::unread)) return;
        int n=thread.size();
        for (int i=0;i<n;i++) thread.addLast(thread.removeFirst().seen());
        dirty=true;
    }

    void flush(long now,boolean closing) {
        if (writeResult!=null && writeResult.isDone()) {
            boolean failed=!writeResult.join();
            if (failed!=saveFailed) PeoplePanel.mailChanged();
            saveFailed=failed;
            writeResult=null;
            if (failed) {
                dirty=true;
                nextFlush=now+60_000;
            }
        }
        if (!dirty || disabled || file==null || !closing && (now<nextFlush || !saving.isDone())) return;
        Path destination=file;
        List<Entry> snapshot=threads.values().stream().flatMap(Collection::stream).toList();
        writeResult=saving=CompletableFuture.supplyAsync(()->write(destination,snapshot),IO);
        dirty=false;
        nextFlush=now+15_000;
    }
    static void awaitClose() { saving.join(); }
    private static boolean write(Path file,List<Entry> snapshot) {
        try {
            var lines=new ArrayDeque<byte[]>();
            byte[] header=header(file).getBytes(UTF_8);
            int size=header.length;
            // Keep the newest records under the global byte cap, including multibyte text.
            var ordered=new ArrayList<>(snapshot);
            ordered.sort(Comparator.comparingLong(Entry::time));
            for (int i=ordered.size()-1;i>=0;i--) {
                byte[] line=ordered.get(i).line();
                if (size+line.length>BYTES) break;
                lines.addFirst(line);
                size+=line.length;
            }
            Files.createDirectories(file.getParent());
            Path temp=Files.createTempFile(file.getParent(),"messages-", ".tmp");
            try {
                try (var output=new java.io.BufferedOutputStream(Files.newOutputStream(temp))) {
                    output.write(header);
                    for (var line:lines) output.write(line);
                }
                try { Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING); }
                catch (AtomicMoveNotSupportedException unsupported) { Files.move(temp,file,StandardCopyOption.REPLACE_EXISTING); }
            } finally { Files.deleteIfExists(temp); }
            return true;
        } catch (IOException | RuntimeException error) {
            Utopia.LOGGER.warn("Cannot save local message history",error);
            return false;
        }
    }
}
