package com.makar.utopia.persistence.player;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Stage 02, detached single-writer protocol. No Forge registration or automatic activation.
 * The exact vanilla image with a new receipt is the only commit point. Never replay slots. */
public final class TransactionCoordinator implements AutoCloseable {
    public enum Durability { REQUIRE_DIRECTORY_FORCE, PROCESS_CRASH_ONLY }
    public enum Outcome { NONE, ABORTED, COMMITTED }
    public enum Store { MARKET, SAFES, ANTENNAS }
    @FunctionalInterface public interface LivePublication { void publish() throws IOException; }
    enum Point { BEFORE_FORCE, BEFORE_MOVE, AFTER_MOVE, AFTER_DIRECTORY_FORCE }
    @FunctionalInterface interface Failpoint { void hit(Point point, Path destination) throws IOException; }
    private enum FileKind {
        PROFILE(null, StrictJson.LIMIT), MARKET("utopia-market.json", 2_000_000),
        MARKET_MIRROR("utopia-market.json.bak", 2_000_000), MARKET_HEAD("utopia-market.sha256",64),
        SAFES("utopia-safes054.dat",32*1024*1024), ANTENNAS("utopia-antennas.json",4_000_000);
        final String file; final int limit;
        FileKind(String file,int limit) { this.file=file; this.limit=limit; }
    }
    private static final int MAGIC=0x55545832, VERSION=1, WAL_LIMIT=64*1024*1024;
    private static final UUID ZERO=new UUID(0,0);
    private final Path world, root, players, backups, data, vanilla, transactions, wal;
    private final PlayerDataStore profiles; // also owns the Foundation process lock
    private final Durability durability;
    private final Failpoint failpoint;
    private final Thread owner=Thread.currentThread();
    private boolean closed, blocked, cacheReadable;
    private record Entry(FileKind kind,String before,byte[] after) {}
    private record Pending(UUID tx,Nickname username,UUID vanillaId,UUID prior,String beforeVanilla,
                           String afterVanilla,long oldRevision,List<Entry> entries) {}

    /** Only the explicit, verified migration/bootstrap procedure may request bootstrap=true.
     * Missing or damaged WAL on an existing transaction directory is never a new world. */
    public TransactionCoordinator(Path world, Durability durability, boolean bootstrap) throws IOException {
        this(world,durability,bootstrap,(p,f)->{});
    }
    TransactionCoordinator(Path path,Durability durability,boolean bootstrap,Failpoint failpoint) throws IOException {
        this.world=path.toRealPath(); this.durability=Objects.requireNonNull(durability);
        this.failpoint=Objects.requireNonNull(failpoint);
        root=world.resolve("utopia"); players=root.resolve("players"); backups=root.resolve("backups");
        data=world.resolve("data"); vanilla=world.resolve("playerdata"); transactions=root.resolve("transactions");
        wal=transactions.resolve("active-v1.wal");
        // Do not create a new Foundation directory when opening an already activated world.
        if(!bootstrap) { dir(root); dir(players); dir(backups); dir(transactions); }
        profiles=new PlayerDataStore(world);
        try {
            dir(data); dir(vanilla);
            if(bootstrap) {
                // No reuse even if a previous interrupted bootstrap left an empty directory.
                Files.createDirectory(transactions); dir(transactions); forceDirectory(root);
                write(wal,encode(null),false);
            }
            dir(transactions); cacheReadable=readWal()==null;
        } catch(IOException|RuntimeException ex) { try { profiles.close(); } catch(IOException e) { ex.addSuppressed(e); } throw ex; }
    }
    private void check() throws IOException {
        if(closed||blocked||Thread.currentThread()!=owner) throw new IOException("Coordinator closed, blocked or wrong thread; restart for recovery");
        for(Path p:List.of(world,root,players,backups,data,vanilla,transactions)) dir(p);
    }
    private static void dir(Path p) throws IOException {
        if(!Files.isDirectory(p,LinkOption.NOFOLLOW_LINKS)||!p.toRealPath().equals(p)) throw new IOException("Unsafe/missing directory: "+p);
    }
    private void forceDirectory(Path p) throws IOException {
        dir(p);
        try(var f=FileChannel.open(p,StandardOpenOption.READ)) { f.force(true); }
        catch(IOException|RuntimeException ex) {
            if(durability==Durability.REQUIRE_DIRECTORY_FORCE) throw new IOException("Cannot force directory: "+p,ex);
            // Explicit opt-in; guarantees limited to process crash, not power loss.
        }
    }
    private static byte[] read(Path p,int limit) throws IOException { dir(p.getParent()); return PlayerDataStore.read(p,limit); }
    private static String hash(byte[] bytes) { return PlayerDataStore.hash(bytes); }
    private static void require(boolean valid,String why) throws IOException { if(!valid) throw new IOException(why); }
    private void write(Path destination,byte[] bytes,boolean replace) throws IOException {
        dir(destination.getParent());
        if(Files.exists(destination,LinkOption.NOFOLLOW_LINKS)) {
            require(replace&&Files.isRegularFile(destination,LinkOption.NOFOLLOW_LINKS),"Unsafe/existing destination: "+destination);
        }
        Path tmp=Files.createTempFile(destination.getParent(),".utopia-txn-",".tmp");
        try {
            try(var f=FileChannel.open(tmp,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS)) {
                var b=ByteBuffer.wrap(bytes); while(b.hasRemaining()) f.write(b);
                failpoint.hit(Point.BEFORE_FORCE,destination); f.force(true);
            }
            failpoint.hit(Point.BEFORE_MOVE,destination);
            if(!replace) require(Files.notExists(destination,LinkOption.NOFOLLOW_LINKS),"Destination appeared: "+destination);
            Files.move(tmp,destination,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            failpoint.hit(Point.AFTER_MOVE,destination); forceDirectory(destination.getParent());
            failpoint.hit(Point.AFTER_DIRECTORY_FORCE,destination);
        } finally { Files.deleteIfExists(tmp); }
    }
    private Path target(Nickname name,FileKind kind) throws IOException {
        if(kind!=FileKind.PROFILE) return data.resolve(kind.file);
        Path found=null;
        try(var files=Files.newDirectoryStream(players)) {
            for(Path p:files) if(p.getFileName().toString().equalsIgnoreCase(name.fileName())) {
                require(found==null,"Profile case collision"); found=p;
            }
        }
        require(found!=null&&found.getFileName().toString().equals(name.fileName()),"Missing/case-conflicting profile: "+name.spelling());
        return found;
    }
    private Path vanillaFile(UUID id) { return vanilla.resolve(id+".dat"); }
    private Pending readWal() throws IOException { return decode(read(wal,WAL_LIMIT)); }
    private void idle() throws IOException {
        if(Thread.currentThread()==owner)cacheReadable=false;
        check();require(readWal()==null,"Pending transaction: recovery required before access");cacheReadable=true;
    }
    /** RAM-only read guard, valid only with the exclusive coordinator and no external writer.
     * Startup/commit/recovery still verify WAL and all relevant files on disk. */
    void checkCachedRead() throws IOException {
        if(closed||blocked||!cacheReadable||Thread.currentThread()!=owner)
            throw new IOException("Cached profile unavailable: coordinator not idle");
    }
    void unloadProfile(Nickname name) throws IOException { profiles.unload(name); }
    public PlayerProfile load(Nickname name) throws IOException { idle(); return profiles.load(name); }
    /** Resolve provisioning reservations under the same exclusive lock, after WAL recovery. */
    public VerifiedIdentities recoverRegistrations(VerifiedIdentities base)throws IOException{
        idle();blocked=true;cacheReadable=false;
        var result=AutoRegistration.recover(world,base,profiles,durability,this::write,this::forceDirectory);
        blocked=false;cacheReadable=true;return result;
    }
    /** Pure preflight before marking the writer blocked. Once reservation publication starts,
     * any failure is uncertain and requires startup recovery before further player/world saves. */
    public VerifiedIdentities register(VerifiedIdentities identities,UUID locator,String name,long cents)throws IOException{
        idle();var intent=AutoRegistration.plan(world,identities,locator,name,cents);
        blocked=true;cacheReadable=false;
        var result=AutoRegistration.publish(world,identities,intent,profiles,durability,this::write,this::forceDirectory);
        blocked=false;cacheReadable=true;return result;
    }

    /** Read a verified stable market image while the WAL is empty. */
    public byte[] marketImage() throws IOException {
        idle(); byte[] image=read(data.resolve(FileKind.MARKET.file),FileKind.MARKET.limit);
        require(Arrays.equals(image,read(data.resolve(FileKind.MARKET_MIRROR.file),FileKind.MARKET_MIRROR.limit))
                &&Arrays.equals(digestBytes(image),read(data.resolve(FileKind.MARKET_HEAD.file),64)),"Market mirror/head mismatch");
        return image;
    }
    public byte[] vanillaImage(UUID id) throws IOException { idle(); return read(vanillaFile(id),TypedNbt.MAX_BYTES); }
    /** Idempotent exact backup, not a second authority. */
    public void backupProfile(PlayerProfile expected) throws IOException {
        idle(); byte[] current=read(target(expected.username(),FileKind.PROFILE),StrictJson.LIMIT);
        require(PlayerProfile.decode(current).equals(PlayerProfile.decode(expected.encode())),"Stale backup snapshot");
        var entry=new Entry(FileKind.PROFILE,hash(current),current);
        var p=new Pending(null,expected.username(),null,null,null,null,expected.revision(),List.of(entry));
        backup(p,entry,current,true);
    }

    /** Detached maintenance only: same lock and WAL gate, no second writer. */
    public List<PlayerProfile> allProfiles() throws IOException {
        idle(); var result=new ArrayList<PlayerProfile>(); var keys=new HashSet<String>();
        try(var files=Files.newDirectoryStream(players)) {
            for(Path file:files) {
                String n=file.getFileName().toString();
                require(n.endsWith(".json"),"Unexpected profile directory entry: "+n);
                Nickname name;
                try {name=new Nickname(n.substring(0,n.length()-5));} catch(IllegalArgumentException ex){throw new IOException("Invalid profile filename",ex);}
                require(keys.add(name.key()),"Profile case collision");
                var p=PlayerProfile.decode(read(file,StrictJson.LIMIT));require(p.username().equals(name),"Profile filename mismatch");result.add(p);
            }
        }
        return List.copyOf(result);
    }
    public byte[] safeImage() throws IOException {idle();return read(data.resolve(FileKind.SAFES.file),FileKind.SAFES.limit);}
    public byte[] antennaImage() throws IOException {idle();return read(data.resolve(FileKind.ANTENNAS.file),FileKind.ANTENNAS.limit);}
    // Append-only administrative intent/outcome records. Never edit or remove an existing record.
    private Path auditDir(boolean create) throws IOException {
        idle();Path p=root.resolve("audit");
        if(create&&Files.notExists(p,LinkOption.NOFOLLOW_LINKS)){Files.createDirectory(p);forceDirectory(root);}
        if(Files.exists(p,LinkOption.NOFOLLOW_LINKS))dir(p);return p;
    }
    void auditWrite(UUID txn,boolean outcome,byte[] record) throws IOException {
        Path dir=auditDir(true);require(record.length>0&&record.length<=8192,"Audit record size");
        Path file=dir.resolve(txn+(outcome?".result.json":".intent.json"));write(file,record,false);
    }
    Map<UUID,byte[]> pendingAdminAudit() throws IOException {
        Path p=auditDir(false);var intents=new HashMap<UUID,byte[]>();var results=new HashSet<UUID>();
        if(Files.notExists(p,LinkOption.NOFOLLOW_LINKS))return intents;
        try(var stream=Files.newDirectoryStream(p)) {
            int count=0;
            for(Path f:stream){require(++count<=200000,"Audit retention limit: maintenance required");String n=f.getFileName().toString();
                if(n.startsWith(".utopia-txn-")&&n.endsWith(".tmp"))continue;
                boolean result=n.endsWith(".result.json");require(result||n.endsWith(".intent.json"),"Unexpected audit file: "+n);
                require(n.length()>=36,"Malformed audit filename");UUID id=PlayerProfile.canonicalUuid(n.substring(0,36));require(n.equals(id+(result?".result.json":".intent.json")),"Malformed audit filename");
                byte[] bytes=read(f,8192);var fields=StrictJson.object(StrictJson.parse(bytes));require(id.toString().equals(StrictJson.string(fields.get("txn"))),"Audit transaction mismatch");
                if(result){String status=StrictJson.string(fields.get("result"));require(status.equals("COMMITTED")||status.equals("ABORTED"),"Malformed audit outcome");results.add(id);}else intents.put(id,bytes);
            }
        }
        require(intents.keySet().containsAll(results),"Audit result without intent");intents.keySet().removeAll(results);return intents;
    }

    /** Only validated business candidates, created on the owning server thread, may reach here.
     * No ordinary failure result after an uncertain write: any exception after preparation starts
     * requires fail-stop; never let a live vanilla save overwrite the commit point. */
    public Outcome commit(UUID tx, UUID vanillaId, UUID expectedPrior, PlayerProfile expected, PlayerProfile next,
                          byte[] vanillaAfter, Map<Store,byte[]> checkpoints, LivePublication publication) throws IOException {
        idle(); Objects.requireNonNull(expected); Objects.requireNonNull(next); Objects.requireNonNull(checkpoints); Objects.requireNonNull(publication);
        require(!checkpoints.keySet().stream().anyMatch(Objects::isNull),"Null checkpoint kind");
        require(tx!=null&&!ZERO.equals(tx)&&vanillaId!=null&&!ZERO.equals(vanillaId),"Invalid transaction/vanilla UUID");
        require(expected.username().equals(next.username())&&expected.revision()!=Long.MAX_VALUE
                &&next.revision()==expected.revision()+1,"Invalid profile transition");
        byte[] previousProfile=read(target(expected.username(),FileKind.PROFILE),StrictJson.LIMIT);
        require(PlayerProfile.decode(previousProfile).equals(PlayerProfile.decode(expected.encode())),"Stale profile snapshot");
        byte[] nextProfile=next.encode(); next=PlayerProfile.decode(nextProfile); expected=PlayerProfile.decode(expected.encode());
        byte[] beforeVanilla=read(vanillaFile(vanillaId),TypedNbt.MAX_BYTES);
        vanillaAfter=vanillaAfter.clone();
        UUID prior=InventoryReceipt.read(beforeVanilla,vanillaId);
        require(Objects.equals(prior,expectedPrior)&&!tx.equals(prior)&&tx.equals(InventoryReceipt.read(vanillaAfter,vanillaId)),"Invalid inventory commit receipt");
        require(Objects.equals(next.marketReceipt(),checkpoints.containsKey(Store.MARKET)?tx:expected.marketReceipt()),"Invalid market receipt transition");
        checkReceipt(expected,next,"safeTxn054",checkpoints.containsKey(Store.SAFES),tx);
        checkReceipt(expected,next,"antennaTxn",checkpoints.containsKey(Store.ANTENNAS),tx);
        var entries=new ArrayList<Entry>(); entries.add(new Entry(FileKind.PROFILE,hash(previousProfile),nextProfile));
        if(checkpoints.containsKey(Store.MARKET)) {
            byte[] image=copy(checkpoints,Store.MARKET,FileKind.MARKET.limit);
            CheckpointImages.market(image,vanillaId,expected.username(),tx);
            byte[] oldMarket=read(target(next.username(),FileKind.MARKET),FileKind.MARKET.limit);
            byte[] oldMirror=read(target(next.username(),FileKind.MARKET_MIRROR),FileKind.MARKET_MIRROR.limit);
            byte[] oldHead=read(target(next.username(),FileKind.MARKET_HEAD),64);
            require(Arrays.equals(oldMarket,oldMirror)&&Arrays.equals(oldHead,digestBytes(oldMarket)),"Market baseline not checkpointed/mirrored");
            CheckpointImages.market(oldMarket,vanillaId,expected.username(),expected.marketReceipt());
            CheckpointImages.sameOtherMarketReceipts(oldMarket,image,vanillaId,expected.username());
            entries.add(new Entry(FileKind.MARKET,hash(oldMarket),image));
            entries.add(new Entry(FileKind.MARKET_MIRROR,hash(oldMirror),image));
            entries.add(new Entry(FileKind.MARKET_HEAD,hash(oldHead),digestBytes(image)));
        }
        if(checkpoints.containsKey(Store.SAFES)) {
            byte[] image=copy(checkpoints,Store.SAFES,FileKind.SAFES.limit); CheckpointImages.safes(image);
            byte[] old=read(target(next.username(),FileKind.SAFES),FileKind.SAFES.limit); CheckpointImages.safes(old);
            require(NamedOwnership.safeVersion(old)==NamedOwnership.safeVersion(image),"Safe schema transition requires migration");
            entries.add(new Entry(FileKind.SAFES,hash(old),image));
        }
        if(checkpoints.containsKey(Store.ANTENNAS)) {
            byte[] image=copy(checkpoints,Store.ANTENNAS,FileKind.ANTENNAS.limit); CheckpointImages.antennas(image);
            byte[] old=read(target(next.username(),FileKind.ANTENNAS),FileKind.ANTENNAS.limit); CheckpointImages.antennas(old);
            require(NamedOwnership.antennaVersion(old)==NamedOwnership.antennaVersion(image),"Antenna schema transition requires migration");
            entries.add(new Entry(FileKind.ANTENNAS,hash(old),image));
        }
        var pending=new Pending(tx,next.username(),vanillaId,prior,hash(beforeVanilla),hash(vanillaAfter),expected.revision(),List.copyOf(entries));
        byte[] intent=encode(pending); decode(intent);
        checkBackupTarget(pending,entries.get(0));
        // Fail early on unsupported strict fsync; no inventory changes or live mutation here.
        for(Path p:List.of(world,root,players,backups,data,vanilla,transactions)) forceDirectory(p);
        // Single writer, no autosave or gameplay interleaving from here to RAM publication by caller.
        blocked=true;cacheReadable=false;
        write(wal,intent,true);
        verifyBefore(pending);
        write(vanillaFile(vanillaId),vanillaAfter,true); // COMMIT POINT: receipt + exact inventory image
        Outcome result=resolve(pending,publication);
        require(result==Outcome.COMMITTED,"Inventory commit did not select next");
        blocked=false;cacheReadable=true;
        return result;
    }
    /** Standalone domain checkpoint in named mode. The durable WAL intent itself is the
     * commit point: no player inventory or profile participates, and receipts cannot change.
     * An exception after prepare must not be reported as a normal rejected operation. */
    public Outcome checkpoint(Store store,byte[] image,LivePublication publication)throws IOException {
        idle();Objects.requireNonNull(store);Objects.requireNonNull(publication);
        var entries=new ArrayList<Entry>();
        switch(store){
            case MARKET -> {
                byte[] next=copy(Map.of(store,image),store,FileKind.MARKET.limit);
                byte[] old=read(target(null,FileKind.MARKET),FileKind.MARKET.limit);
                byte[] mirror=read(target(null,FileKind.MARKET_MIRROR),FileKind.MARKET_MIRROR.limit);
                byte[] head=read(target(null,FileKind.MARKET_HEAD),64);
                require(Arrays.equals(old,mirror)&&Arrays.equals(head,digestBytes(old)),"Market baseline not checkpointed/mirrored");
                require(NamedOwnership.marketTokens(old).equals(NamedOwnership.marketTokens(next)),"Standalone market cannot change wallet receipts");
                entries.add(new Entry(FileKind.MARKET,hash(old),next));
                entries.add(new Entry(FileKind.MARKET_MIRROR,hash(mirror),next));
                entries.add(new Entry(FileKind.MARKET_HEAD,hash(head),digestBytes(next)));
            }
            case SAFES -> {
                byte[] next=copy(Map.of(store,image),store,FileKind.SAFES.limit);
                byte[] old=read(target(null,FileKind.SAFES),FileKind.SAFES.limit);
                NamedOwnership.validateSafes(old);NamedOwnership.validateSafes(next);
                entries.add(new Entry(FileKind.SAFES,hash(old),next));
            }
            case ANTENNAS -> {
                byte[] next=copy(Map.of(store,image),store,FileKind.ANTENNAS.limit);
                byte[] old=read(target(null,FileKind.ANTENNAS),FileKind.ANTENNAS.limit);
                NamedOwnership.validateAntennas(old);NamedOwnership.validateAntennas(next);
                entries.add(new Entry(FileKind.ANTENNAS,hash(old),next));
            }
        }
        var pending=new Pending(UUID.randomUUID(),null,null,null,null,null,-1,List.copyOf(entries));
        byte[] intent=encode(pending);decode(intent);
        for(Path p:List.of(world,root,data,transactions))forceDirectory(p);
        for(Entry e:entries)require(hash(read(target(null,e.kind),e.kind.limit)).equals(e.before),"Standalone participant changed before prepare");
        // Unlike a player operation, publication of this intent selects next. Recovery is redo only.
        blocked=true;cacheReadable=false;write(wal,intent,true);
        Outcome outcome=resolveGlobal(pending,publication);
        blocked=false;cacheReadable=true;return outcome;
    }
    private Outcome resolveGlobal(Pending p,LivePublication publication)throws IOException {
        forceDirectory(transactions);
        // Verify all generations before writing any file; never overwrite a third generation.
        for(Entry e:p.entries){String actual=hash(read(target(null,e.kind),e.kind.limit));require(actual.equals(e.before)||actual.equals(hash(e.after)),"Unrelated standalone generation: "+e.kind);}
        for(Entry e:p.entries){Path path=target(null,e.kind);String actual=hash(read(path,e.kind.limit));String next=hash(e.after);
            require(actual.equals(e.before)||actual.equals(next),"Standalone generation changed during recovery");
            if(!actual.equals(next))write(path,e.after,true);else forceDirectory(path.getParent());}
        publication.publish();
        for(Entry e:p.entries)require(hash(read(target(null,e.kind),e.kind.limit)).equals(hash(e.after)),"Standalone checkpoint verification failed");
        clear();return Outcome.COMMITTED;
    }
    /** Stage 06.3 must use this gate before any live save or shutdown after a failed commit. */
    public boolean usableOnOwnerThread(){return Thread.currentThread()==owner&&!closed&&!blocked&&cacheReadable;}

    private static byte[] copy(Map<Store,byte[]> images,Store store,int limit) throws IOException {
        byte[] b=images.get(store); require(b!=null&&b.length>0&&b.length<=limit,"Invalid checkpoint size: "+store); return b.clone();
    }
    private static UUID receipt(PlayerProfile p,String key) throws IOException {
        var t=TypedNbt.get(p.journal(),key); return t==null?null:TypedNbt.uuid(t);
    }
    private static void checkReceipt(PlayerProfile old,PlayerProfile next,String key,boolean changed,UUID tx) throws IOException {
        require(Objects.equals(receipt(next,key),changed?tx:receipt(old,key)),"Invalid receipt transition: "+key);
    }
    private static byte[] digestBytes(byte[] b) { return hash(b).getBytes(StandardCharsets.US_ASCII); }
    private void verifyBefore(Pending p) throws IOException {
        byte[] current=read(vanillaFile(p.vanillaId),TypedNbt.MAX_BYTES);
        require(hash(current).equals(p.beforeVanilla)&&Objects.equals(InventoryReceipt.read(current,p.vanillaId),p.prior),"Vanilla generation changed before commit");
        for(Entry e:p.entries) require(hash(read(target(p.username,e.kind),e.kind.limit)).equals(e.before),"Participant changed before commit: "+e.kind);
    }
    /** Must be called on startup before any vanilla login/save or legacy store recovery.
     * Never invoke on the failed live instance. Missing playerdata while pending blocks recovery. */
    public Outcome recover() throws IOException {
        if(Thread.currentThread()==owner)cacheReadable=false;
        check(); Pending p=readWal(); if(p==null) { cacheReadable=true;return Outcome.NONE; }
        blocked=true; Outcome out=p.username==null?resolveGlobal(p,()->{}):resolve(p,()->{}); blocked=false;cacheReadable=true;return out;
    }
    private Outcome resolve(Pending p,LivePublication publication) throws IOException {
        byte[] inventory=read(vanillaFile(p.vanillaId),TypedNbt.MAX_BYTES);
        UUID token=InventoryReceipt.read(inventory,p.vanillaId); String digest=hash(inventory);
        if(Objects.equals(token,p.prior)&&digest.equals(p.beforeVanilla)) {
            // No participant may have changed before the commit point; never undo a third generation.
            verifyBefore(p); clear(); return Outcome.ABORTED;
        }
        require(p.tx.equals(token)&&digest.equals(p.afterVanilla),"Unrelated or modified vanilla generation; retain WAL");
        forceDirectory(vanilla);
        // Check every participant before writing any; partial replay is permitted only for old/new generations.
        for(Entry e:p.entries) {
            String current=hash(read(target(p.username,e.kind),e.kind.limit));
            require(current.equals(e.before)||current.equals(hash(e.after)),"Unrelated participant generation: "+e.kind);
        }
        for(Entry e:p.entries) {
            Path path=target(p.username,e.kind); byte[] current=read(path,e.kind.limit);
            String actual=hash(current), after=hash(e.after);
            require(actual.equals(e.before)||actual.equals(after),"Participant changed during recovery: "+e.kind);
            if(e.kind==FileKind.PROFILE) backup(p,e,current,actual.equals(e.before));
            if(!actual.equals(after)) write(path,e.after,true);
            else forceDirectory(path.getParent());
        }
        profiles.unload(p.username);
        for(Entry e:p.entries) require(hash(read(target(p.username,e.kind),e.kind.limit)).equals(hash(e.after)),"Checkpoint verification failed: "+e.kind);
        require(hash(read(vanillaFile(p.vanillaId),TypedNbt.MAX_BYTES)).equals(p.afterVanilla),"Vanilla changed during recovery");
        // The WAL must remain pending until the runtime installs its new RAM state.
        // No events, autosave, world changes or client notifications in this callback.
        publication.publish();
        require(hash(read(vanillaFile(p.vanillaId),TypedNbt.MAX_BYTES)).equals(p.afterVanilla),"Vanilla changed during live publication");
        for(Entry e:p.entries) require(hash(read(target(p.username,e.kind),e.kind.limit)).equals(hash(e.after)),"Participant changed during live publication: "+e.kind);
        clear(); return Outcome.COMMITTED;
    }
    private Path checkBackupTarget(Pending p,Entry e) throws IOException {
        Path backupDir=backups.resolve(p.username.spelling());
        try(var files=Files.newDirectoryStream(backups)) { for(Path file:files) if(file.getFileName().toString().equalsIgnoreCase(p.username.spelling())) require(file.equals(backupDir),"Backup spelling collision"); }
        Path file=backupDir.resolve(p.oldRevision+"-"+e.before+".json");
        if(Files.exists(backupDir,LinkOption.NOFOLLOW_LINKS)) {
            dir(backupDir);
            try(var files=Files.newDirectoryStream(backupDir,p.oldRevision+"-*.json")) { for(Path f:files) require(f.equals(file),"Divergent profile backup generation"); }
            if(Files.exists(file,LinkOption.NOFOLLOW_LINKS)) require(hash(read(file,StrictJson.LIMIT)).equals(e.before),"Profile backup mismatch");
        }
        return file;
    }
    private void backup(Pending p,Entry e,byte[] current,boolean isBefore) throws IOException {
        Path file=checkBackupTarget(p,e), backupDir=file.getParent();
        if(Files.notExists(backupDir,LinkOption.NOFOLLOW_LINKS)) {
            require(isBefore,"Missing profile backup after publication"); Files.createDirectory(backupDir);
        }
        dir(backupDir); forceDirectory(backups);
        if(Files.notExists(file,LinkOption.NOFOLLOW_LINKS)) {
            require(isBefore,"Missing required previous profile backup"); write(file,current,false);
        }
        require(hash(read(file,StrictJson.LIMIT)).equals(e.before),"Profile backup mismatch"); forceDirectory(backupDir);
    }
    private void clear() throws IOException { write(wal,encode(null),true); }

    private static byte[] encode(Pending p) throws IOException {
        var b=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(b)) {
            out.writeInt(MAGIC); out.writeInt(VERSION); out.writeByte(p==null?0:p.username==null?2:1);
            if(p!=null&&p.username==null){
                uuid(out,p.tx);out.writeInt(p.entries.size());
                for(Entry e:p.entries){out.writeByte(e.kind.ordinal());out.writeUTF(e.before);out.writeInt(e.after.length);out.write(e.after);}
            }else if(p!=null) {
                uuid(out,p.tx); out.writeUTF(p.username.spelling()); uuid(out,p.vanillaId);
                out.writeBoolean(p.prior!=null); if(p.prior!=null) uuid(out,p.prior);
                out.writeUTF(p.beforeVanilla); out.writeUTF(p.afterVanilla); out.writeLong(p.oldRevision); out.writeInt(p.entries.size());
                for(Entry e:p.entries) { out.writeByte(e.kind.ordinal()); out.writeUTF(e.before); out.writeInt(e.after.length); out.write(e.after); }
            }
        }
        byte[] body=b.toByteArray(); require(body.length<=WAL_LIMIT-64,"WAL size limit");
        b.write(digestBytes(body)); return b.toByteArray();
    }
    private static Pending decode(byte[] bytes) throws IOException {
        require(bytes.length>=73&&bytes.length<=WAL_LIMIT,"WAL size invalid");
        byte[] body=Arrays.copyOf(bytes,bytes.length-64);
        require(MessageDigest.isEqual(Arrays.copyOfRange(bytes,body.length,bytes.length),digestBytes(body)),"WAL checksum mismatch");
        try(var in=new DataInputStream(new ByteArrayInputStream(body))) {
            require(in.readInt()==MAGIC&&in.readInt()==VERSION,"Unsupported WAL format");
            int phase=in.readUnsignedByte(); if(phase==0) { require(in.read()==-1,"Trailing empty WAL data"); return null; }
            if(phase==2){
                UUID tx=uuid(in);int n=in.readInt();require(!ZERO.equals(tx)&&n>=1&&n<=3,"Invalid standalone WAL metadata");
                var entries=new ArrayList<Entry>();int last=0;
                for(int i=0;i<n;i++){
                    int k=in.readUnsignedByte();require(k>last&&k<FileKind.values().length,"Invalid standalone participant");last=k;
                    FileKind kind=FileKind.values()[k];String old=readHash(in);int length=in.readInt();
                    require(length>0&&length<=kind.limit&&length<=in.available(),"Invalid standalone payload size");
                    byte[] payload=in.readNBytes(length);require(payload.length==length,"Truncated standalone payload");entries.add(new Entry(kind,old,payload));
                }
                require(in.read()==-1,"Trailing standalone WAL bytes");
                if(n==3){
                    require(entries.get(0).kind==FileKind.MARKET&&entries.get(1).kind==FileKind.MARKET_MIRROR&&entries.get(2).kind==FileKind.MARKET_HEAD,"Incomplete standalone market bundle");
                    byte[] m=entries.get(0).after;NamedOwnership.marketTokens(m);
                    require(entries.get(0).before.equals(entries.get(1).before)&&Arrays.equals(m,entries.get(1).after)&&Arrays.equals(digestBytes(m),entries.get(2).after),"Invalid standalone market bundle");
                }else if(n==1&&entries.get(0).kind==FileKind.SAFES)NamedOwnership.validateSafes(entries.get(0).after);
                else if(n==1&&entries.get(0).kind==FileKind.ANTENNAS)NamedOwnership.validateAntennas(entries.get(0).after);
                else throw new IOException("Invalid standalone participant set");
                return new Pending(tx,null,null,null,null,null,-1,List.copyOf(entries));
            }
            require(phase==1,"Unknown WAL phase"); UUID tx=uuid(in); Nickname name=new Nickname(in.readUTF()); UUID id=uuid(in);
            UUID prior=in.readBoolean()?uuid(in):null;
            String before=readHash(in),after=readHash(in); long revision=in.readLong(); int n=in.readInt();
            require(!ZERO.equals(tx)&&!ZERO.equals(id)&&!tx.equals(prior)&&!before.equals(after)&&revision>=0&&revision<Long.MAX_VALUE&&n>=1&&n<=FileKind.values().length,"Invalid WAL metadata");
            var entries=new ArrayList<Entry>(); int last=-1;
            for(int i=0;i<n;i++) {
                int k=in.readUnsignedByte(); require(k>last&&k<FileKind.values().length,"Unknown/duplicate/out-of-order participant"); last=k;
                FileKind kind=FileKind.values()[k]; String old=readHash(in); int length=in.readInt();
                require(length>0&&length<=kind.limit&&length<=in.available(),"Invalid participant payload size");
                byte[] payload=in.readNBytes(length); require(payload.length==length,"Truncated participant"); entries.add(new Entry(kind,old,payload));
            }
            require(in.read()==-1&&entries.get(0).kind==FileKind.PROFILE,"Invalid WAL participant set");
            PlayerProfile next=PlayerProfile.decode(entries.get(0).after);
            require(next.username().equals(name)&&next.revision()==revision+1,"WAL profile mismatch");
            Map<FileKind,Entry> map=new EnumMap<>(FileKind.class); for(Entry e:entries) map.put(e.kind,e);
            boolean market=map.containsKey(FileKind.MARKET);
            require(market==map.containsKey(FileKind.MARKET_MIRROR)&&market==map.containsKey(FileKind.MARKET_HEAD),"Incomplete market bundle");
            if(market) {
                byte[] image=map.get(FileKind.MARKET).after;
                require(tx.equals(next.marketReceipt())&&Arrays.equals(image,map.get(FileKind.MARKET_MIRROR).after)&&Arrays.equals(digestBytes(image),map.get(FileKind.MARKET_HEAD).after),"WAL market mismatch");
                CheckpointImages.market(image,id,name,tx);
            }
            if(map.containsKey(FileKind.SAFES)) { require(tx.equals(receipt(next,"safeTxn054")),"WAL safe receipt mismatch"); CheckpointImages.safes(map.get(FileKind.SAFES).after); }
            if(map.containsKey(FileKind.ANTENNAS)) { require(tx.equals(receipt(next,"antennaTxn")),"WAL antenna receipt mismatch"); CheckpointImages.antennas(map.get(FileKind.ANTENNAS).after); }
            return new Pending(tx,name,id,prior,before,after,revision,List.copyOf(entries));
        } catch(IllegalArgumentException ex) { throw new IOException("Invalid WAL metadata",ex); }
    }
    private static String readHash(DataInputStream in) throws IOException { String s=in.readUTF(); require(s.matches("[0-9a-f]{64}"),"Invalid WAL digest"); return s; }
    private static void uuid(DataOutputStream out,UUID id) throws IOException { out.writeLong(id.getMostSignificantBits()); out.writeLong(id.getLeastSignificantBits()); }
    private static UUID uuid(DataInputStream in) throws IOException { return new UUID(in.readLong(),in.readLong()); }
    @Override public void close() throws IOException {
        if(Thread.currentThread()!=owner) throw new IOException("Wrong thread");
        if(!closed) { closed=true; profiles.close(); }
    }
}
