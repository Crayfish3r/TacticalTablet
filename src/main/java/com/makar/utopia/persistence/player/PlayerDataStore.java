package com.makar.utopia.persistence.player;

import java.io.IOException;
import java.nio.channels.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;

/** Detached storage foundation, NOT registered with live Forge lifecycle. One process/thread writer. */
public final class PlayerDataStore implements AutoCloseable {
    public record WriteResult(boolean directorySynced) {}
    enum Point { BEFORE_FORCE, BEFORE_MOVE, AFTER_MOVE }
    @FunctionalInterface interface Failpoint {void hit(Point point,Path path)throws IOException;}
    private final Path root,players,backups;
    private final FileChannel channel; private final FileLock lock;
    private final Thread owner=Thread.currentThread();private boolean closed;
    private final Map<String,Entry> cache=new HashMap<>();
    private record Entry(PlayerProfile profile,String hash){}
    private final Failpoint failpoint;
    public PlayerDataStore(Path world)throws IOException{this(world,(p,f)->{});}
    PlayerDataStore(Path world,Failpoint failpoint)throws IOException{
        this.failpoint=Objects.requireNonNull(failpoint);Path real=world.toRealPath();
        root=directory(real.resolve("utopia"));players=directory(root.resolve("players"));backups=directory(root.resolve("backups"));
        Path lf=root.resolve("foundation.lock");channel=FileChannel.open(lf,StandardOpenOption.CREATE,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
        try{lock=channel.tryLock();if(lock==null)throw new IOException("Foundation store locked");}catch(IOException|RuntimeException ex){channel.close();throw new IOException("Cannot lock foundation store",ex);}
    }
    private static Path directory(Path p)throws IOException{try{Files.createDirectory(p);}catch(FileAlreadyExistsException ignored){}checkDir(p);return p;}
    private static void checkDir(Path p)throws IOException{if(!Files.isDirectory(p,LinkOption.NOFOLLOW_LINKS)||!p.toRealPath().equals(p))throw new IOException("Unsafe directory: "+p);}
    private void check()throws IOException{if(closed||Thread.currentThread()!=owner)throw new IOException("Store closed or wrong thread");checkDir(root);checkDir(players);checkDir(backups);}
    private static Optional<Path> locate(Path dir,Nickname name,boolean json)throws IOException{
        Path found=null;String target=json?name.fileName():name.spelling();try(var files=Files.newDirectoryStream(dir)){
            for(Path p:files)if(p.getFileName().toString().equalsIgnoreCase(target)){if(found!=null)throw new IOException("Case-insensitive collision: "+name.key());found=p;}
        }return Optional.ofNullable(found);
    }
    static byte[] read(Path p,int limit)throws IOException{if(!Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS))throw new IOException("Unsafe/missing file: "+p);try(var in=Files.newInputStream(p,LinkOption.NOFOLLOW_LINKS)){byte[] b=in.readNBytes(limit+1);if(b.length>limit)throw new IOException("Oversized file: "+p);return b;}}
    static String hash(byte[] b){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}catch(NoSuchAlgorithmException e){throw new AssertionError(e);}}
    /** Missing is an error; never synthesize an economy. Case lookup resolves existing spelling only. */
    public PlayerProfile load(Nickname name)throws IOException{
        check();var e=cache.get(name.key());if(e!=null)return e.profile;
        Path path=locate(players,name,true).orElseThrow(()->new IOException("Missing profile: "+name.spelling()));byte[] bytes=read(path,StrictJson.LIMIT);var p=PlayerProfile.decode(bytes);
        if(!path.getFileName().toString().equals(p.username().fileName())||!p.username().key().equals(name.key()))throw new IOException("Filename/profile identity mismatch");
        cache.put(name.key(),new Entry(p,hash(bytes)));return p;
    }
    /** Pure cache eviction, including a failed live session. Does not inspect/write disk. */
    public void unload(Nickname name)throws IOException{if(closed||Thread.currentThread()!=owner)throw new IOException("Store closed or wrong thread");cache.remove(name.key());}
    /** Explicit creation only; caller must establish that profile is genuinely new. */
    public WriteResult create(PlayerProfile p)throws IOException{
        check();if(p.revision()!=0||cache.containsKey(p.username().key())||locate(players,p.username(),true).isPresent()||locate(backups,p.username(),false).isPresent())throw new IOException("Profile or prior generation exists");
        byte[] bytes=p.encode();var canonical=PlayerProfile.decode(bytes);var result=publish(players.resolve(p.username().fileName()),bytes,false);cache.put(p.username().key(),new Entry(canonical,hash(bytes)));return new WriteResult(result.directorySynced&&forceDir(root)&&forceDir(root.getParent()));
    }
    /** Update by expected revision, immutable canonical spelling, and unchanged on-disk generation. */
    public WriteResult save(long expected,PlayerProfile next)throws IOException{
        check();var old=load(next.username());var entry=cache.get(next.username().key());
        if(expected!=old.revision()||expected==Long.MAX_VALUE||next.revision()!=expected+1||!old.username().equals(next.username()))throw new IOException("Stale revision or nickname change");
        Path destination=locate(players,old.username(),true).orElseThrow(()->new IOException("Profile disappeared"));
        if(!destination.getFileName().toString().equals(old.username().fileName()))throw new IOException("Profile renamed externally");
        byte[] previous=read(destination,StrictJson.LIMIT);if(!hash(previous).equals(entry.hash))throw new IOException("Profile changed externally");
        byte[] bytes=next.encode();var canonical=PlayerProfile.decode(bytes);
        Path backupDir=locate(backups,old.username(),false).orElse(backups.resolve(old.username().spelling()));
        if(!backupDir.getFileName().toString().equals(old.username().spelling()))throw new IOException("Backup spelling collision");directory(backupDir);
        Path backup=backupDir.resolve(expected+"-"+entry.hash+".json");
        // A divergent backup for this revision is a conflict, not a second candidate.
        try(var files=Files.newDirectoryStream(backupDir,expected+"-*.json")){for(var f:files)if(!f.equals(backup))throw new IOException("Divergent backup generation");}
        boolean backupSynced;
        if(Files.exists(backup,LinkOption.NOFOLLOW_LINKS)){if(!Arrays.equals(previous,read(backup,StrictJson.LIMIT)))throw new IOException("Backup mismatch");backupSynced=forceDir(backupDir);}
        else backupSynced=publish(backup,previous,false).directorySynced;
        var result=publish(destination,bytes,true);cache.put(next.username().key(),new Entry(canonical,hash(bytes)));return new WriteResult(backupSynced&&forceDir(backups)&&result.directorySynced);
    }
    private WriteResult publish(Path destination,byte[] bytes,boolean replace)throws IOException{
        checkDir(destination.getParent());Path tmp=Files.createTempFile(destination.getParent(),".foundation-",".tmp");boolean moved=false;
        try{
            try(var f=FileChannel.open(tmp,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS)){var b=java.nio.ByteBuffer.wrap(bytes);while(b.hasRemaining())f.write(b);failpoint.hit(Point.BEFORE_FORCE,destination);f.force(true);}
            failpoint.hit(Point.BEFORE_MOVE,destination);
            if(!replace&&Files.exists(destination,LinkOption.NOFOLLOW_LINKS))throw new IOException("Destination exists");
            // Single cooperating writer protected by process lock. No non-atomic fallback.
            Files.move(tmp,destination,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);moved=true;
            boolean synced;try{failpoint.hit(Point.AFTER_MOVE,destination);synced=forceDir(destination.getParent());}catch(IOException|RuntimeException ex){synced=false;}
            return new WriteResult(synced);
        }finally{if(!moved)Files.deleteIfExists(tmp);}
    }
    private static boolean forceDir(Path p){try(var f=FileChannel.open(p,StandardOpenOption.READ)){f.force(true);return true;}catch(IOException|RuntimeException ex){return false;}}
    @Override public void close()throws IOException{if(Thread.currentThread()!=owner)throw new IOException("Wrong thread");if(!closed){closed=true;cache.clear();try{lock.release();}finally{channel.close();}}}
}
