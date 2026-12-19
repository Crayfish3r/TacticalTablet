package com.makar.utopia.persistence.player;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** Standalone Java 17 regression probe; no Minecraft mocks masquerading as a Forge test. */
public final class TransactionIntegrityProbe {
    private static final UUID ID=UUID.fromString("a4b9d1c0-0000-4000-8000-000000000001");
    private static final UUID PRIOR=UUID.fromString("a4b9d1c0-0000-4000-8000-000000000002");
    private static final UUID TX=UUID.fromString("a4b9d1c0-0000-4000-8000-000000000003");
    private static final UUID OTHER=UUID.fromString("a4b9d1c0-0000-4000-8000-000000000004");
    private static final Nickname NAME=new Nickname("ProbePlayer");
    private static final TransactionCoordinator.Durability MODE=System.getProperty("os.name").startsWith("Windows")
            ?TransactionCoordinator.Durability.PROCESS_CRASH_ONLY:TransactionCoordinator.Durability.REQUIRE_DIRECTORY_FORCE;
    private static int assertions;
    private static void ok(boolean b,String why) { assertions++; if(!b) throw new AssertionError(why); }
    @FunctionalInterface interface Operation { void run() throws Exception; }
    private static void rejects(Operation op,String why) throws Exception {
        try { op.run(); } catch(IOException ex) { assertions++; return; } throw new AssertionError("Expected rejection: "+why);
    }
    private static TypedNbt.Tag num(int type,long x) { return new TypedNbt.Tag(type,x); }
    private static TypedNbt.Tag str(String x) { return new TypedNbt.Tag(8,x); }
    private static TypedNbt.Tag uuid(UUID u) { return new TypedNbt.Tag(11,List.of((long)(int)(u.getMostSignificantBits()>>>32),(long)(int)u.getMostSignificantBits(),(long)(int)(u.getLeastSignificantBits()>>>32),(long)(int)u.getLeastSignificantBits())); }
    private static TypedNbt.Tag compound(Map<String,TypedNbt.Tag> m) { return TypedNbt.compound(new TreeMap<>(m)); }
    private static TypedNbt.Tag list(List<TypedNbt.Tag> a) { return new TypedNbt.Tag(9,new TypedNbt.Sequence(10,a)); }
    private static byte[] gzip(TypedNbt.Tag tag) throws IOException {
        var b=new ByteArrayOutputStream(); try(var zip=new GZIPOutputStream(b)) { zip.write(TypedNbt.write(tag)); } return b.toByteArray();
    }
    private static TypedNbt.Tag item(int count) {
        return compound(Map.of("id",str("utopia:fixture"),"Count",num(1,count),"Slot",num(1,0),"tag",compound(Map.of("long",num(4,Long.MAX_VALUE-12))),"ForgeCaps",compound(Map.of("fixture",num(4,9007199254740993L)))));
    }
    private static byte[] vanilla(UUID receipt,int count) throws IOException {
        return gzip(compound(Map.of("UUID",uuid(ID),"Inventory",list(List.of(item(count))),"ForgeData",compound(Map.of("PlayerPersisted",compound(Map.of(InventoryReceipt.KEY,uuid(receipt),"foreign",num(4,42))),"foreignMod",str("unchanged"))),"Health",num(2,20))));
    }
    private static PlayerProfile profile(long rev,long balance,UUID receipt) throws IOException {
        return PlayerProfile.decode(new PlayerProfile(NAME,rev,balance,compound(Map.of("delivery31",str("END"),"rep_HILL",num(3,123),"safeTxn054",uuid(receipt),"antennaTxn",uuid(receipt),"opaque",num(4,Long.MAX_VALUE-3))),receipt,compound(Map.of())).encode());
    }
    private static byte[] market(UUID receipt,int count) {
        return ("{\"next\":{\"goods\":{\"HILL/utopia:fixture/\":{\"count\":"+count+",\"tick\":1,\"passiveTick\":0}},\"orders\":{},\"event\":0,\"used\":{}},\"walletTokens\":{\""+ID+"\":\""+receipt+"\",\""+OTHER+"\":\"\"}}").getBytes(StandardCharsets.UTF_8);
    }
    private static byte[] safe(int count) throws IOException {
        var slots=new ArrayList<TypedNbt.Tag>(); slots.add(item(count)); for(int i=1;i<54;i++) slots.add(compound(Map.of("id",str("minecraft:air"),"Count",num(1,0))));
        var record=compound(Map.of("owner",uuid(ID),"id",uuid(OTHER),"slot",num(3,1),"revision",num(4,count),"items",list(slots),"breached",num(1,0),"dimension",str("minecraft:overworld"),"pos",num(4,123),"facing",str("north")));
        return gzip(compound(Map.of("version",num(3,2),"next",list(List.of(record)))));
    }
    private static byte[] antenna(int n) { return ("{\"version\":1,\"next\":{\"live\":{},\"legacyReturns\":[{\"dimension\":\"minecraft:overworld\",\"pos\":"+n+"}]}}").getBytes(StandardCharsets.UTF_8); }
    private record Fixture(Path world,PlayerProfile before,PlayerProfile after,byte[] oldVanilla,byte[] newVanilla,Map<TransactionCoordinator.Store,byte[]> oldStores,Map<TransactionCoordinator.Store,byte[]> newStores) {
        Path vanillaFile() { return world.resolve("playerdata").resolve(ID+".dat"); }
        Path profileFile() { return world.resolve("utopia/players").resolve(NAME.fileName()); }
        Path wal() { return world.resolve("utopia/transactions/active-v1.wal"); }
        Path data(String name) { return world.resolve("data").resolve(name); }
    }
    private static Fixture fixture(Path world,boolean init) throws Exception {
        var f=new Fixture(world,profile(0,1000,PRIOR),profile(1,700,TX),vanilla(PRIOR,2),vanilla(TX,3),Map.of(TransactionCoordinator.Store.MARKET,market(PRIOR,10),TransactionCoordinator.Store.SAFES,safe(2),TransactionCoordinator.Store.ANTENNAS,antenna(1)),Map.of(TransactionCoordinator.Store.MARKET,market(TX,9),TransactionCoordinator.Store.SAFES,safe(1),TransactionCoordinator.Store.ANTENNAS,antenna(2)));
        if(init) {
            Files.createDirectory(world.resolve("data")); Files.createDirectory(world.resolve("playerdata"));
            try(var store=new PlayerDataStore(world)) { store.create(f.before); }
            Files.write(f.vanillaFile(),f.oldVanilla); byte[] m=f.oldStores.get(TransactionCoordinator.Store.MARKET);
            Files.write(f.data("utopia-market.json"),m); Files.write(f.data("utopia-market.json.bak"),m); Files.writeString(f.data("utopia-market.sha256"),PlayerDataStore.hash(m));
            Files.write(f.data("utopia-safes054.dat"),f.oldStores.get(TransactionCoordinator.Store.SAFES)); Files.write(f.data("utopia-antennas.json"),f.oldStores.get(TransactionCoordinator.Store.ANTENNAS));
            try(var c=new TransactionCoordinator(world,MODE,true)) { ok(c.recover()==TransactionCoordinator.Outcome.NONE,"bootstrap idle"); }
        }
        return f;
    }
    private static void execute(TransactionCoordinator c,Fixture f) throws IOException { c.commit(TX,ID,PRIOR,f.before,f.after,f.newVanilla,f.newStores,()->{}); }
    private static void same(Path path,byte[] bytes) throws IOException { ok(Arrays.equals(Files.readAllBytes(path),bytes),"byte equality "+path.getFileName()); }
    private static boolean newVanilla(Fixture f) throws IOException { return TX.equals(InventoryReceipt.read(Files.readAllBytes(f.vanillaFile()),ID)); }
    private static void verify(Fixture f,boolean committed) throws Exception {
        var expected=committed?f.after:f.before; var stores=committed?f.newStores:f.oldStores;
        same(f.profileFile(),expected.encode()); same(f.vanillaFile(),committed?f.newVanilla:f.oldVanilla);
        var m=stores.get(TransactionCoordinator.Store.MARKET); same(f.data("utopia-market.json"),m); same(f.data("utopia-market.json.bak"),m);
        ok(Files.readString(f.data("utopia-market.sha256")).equals(PlayerDataStore.hash(m)),"market digest");
        same(f.data("utopia-safes054.dat"),stores.get(TransactionCoordinator.Store.SAFES)); same(f.data("utopia-antennas.json"),stores.get(TransactionCoordinator.Store.ANTENNAS));
        try(var c=new TransactionCoordinator(f.world,MODE,false)) {
            ok(c.recover()==TransactionCoordinator.Outcome.NONE,"idempotent recovery"); ok(c.load(NAME).equals(expected),"profile cache");
        }
        if(committed) {
            Path backup=f.world.resolve("utopia/backups").resolve(NAME.spelling()).resolve("0-"+PlayerDataStore.hash(f.before.encode())+".json"); same(backup,f.before.encode());
        }
    }
    private static void rm(Path p) throws IOException { try(var walk=Files.walk(p)) { for(Path file:walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(file); } }
    @FunctionalInterface interface Scenario { void run(Fixture f) throws Exception; }
    private static void withFixture(Scenario test) throws Exception { Path p=Files.createTempDirectory("utopia-txn-probe-"); try { test.run(fixture(p,true)); } finally { rm(p); } }
    private static TransactionCoordinator.Failpoint failAt(int step) {
        int[] count={0}; return (point,path)->{if(++count[0]==step)throw new IOException("injected "+point+" "+path.getFileName());};
    }
    private static void interruptedAfterVanilla(Fixture f) throws Exception {
        try(var c=new TransactionCoordinator(f.world,MODE,false,(point,path)->{if(path.equals(f.vanillaFile())&&point==TransactionCoordinator.Point.AFTER_MOVE)throw new IOException("commit point reached");})) {
            rejects(()->execute(c,f),"injected after vanilla move"); rejects(()->c.load(NAME),"failed instance blocked");
        }
        ok(newVanilla(f),"receipt already durable/visible");
    }
    private static void recover(Fixture f) throws Exception { try(var c=new TransactionCoordinator(f.world,MODE,false)) { c.recover(); } }
    public static void main(String[] args) throws Exception {
        if(args.length!=0) {
            // Child only, fixture created by parent. No use of arbitrary world paths in normal test mode.
            if(args.length!=3||!args[0].equals("--crash-child")) throw new IllegalArgumentException("Invalid probe arguments");
            var f=fixture(Path.of(args[1]),false); int step=Integer.parseInt(args[2]); int[] n={0};
            try(var c=new TransactionCoordinator(f.world,MODE,false,(point,path)->{if(++n[0]==step)Runtime.getRuntime().halt(73);})) { execute(c,f); }
            throw new AssertionError("Crash failpoint not reached");
        }
        withFixture(f->{try(var c=new TransactionCoordinator(f.world,MODE,false)){ok(c.commit(TX,ID,PRIOR,f.before,f.after,f.newVanilla,f.newStores,()->{})==TransactionCoordinator.Outcome.COMMITTED,"commit");rejects(()->execute(c,f),"stale replay");} verify(f,true);});
        // 10 publications: WAL, vanilla, profile backup, profile, market primary/mirror/head, safe, antenna, empty WAL.
        for(int i=1;i<=40;i++) { final int at=i; withFixture(f->{try(var c=new TransactionCoordinator(f.world,MODE,false,failAt(at))) { rejects(()->execute(c,f),"publication failpoint "+at); }
            boolean committed=newVanilla(f); recover(f); verify(f,committed); }); }
        // Recovery can itself fail at any of the eight remaining publications (backup, profile, three market, safe, antenna, empty WAL).
        for(int i=1;i<=32;i++) { final int at=i; withFixture(f->{interruptedAfterVanilla(f); try(var c=new TransactionCoordinator(f.world,MODE,false,failAt(at))) { rejects(c::recover,"recovery failpoint "+at); }
            recover(f); verify(f,true); }); }
        // Real abrupt child JVM termination, with finally blocks not run, across the commit point and checkpoint.
        for(int at:new int[]{2,3,6,7,10,14,18,22,26,30,34,38,39}) withFixture(f->{
            String java=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
            var child=new ProcessBuilder(java,"-cp",System.getProperty("java.class.path"),TransactionIntegrityProbe.class.getName(),"--crash-child",f.world.toString(),Integer.toString(at)).inheritIO().start();
            ok(child.waitFor()==73,"child halted at "+at); boolean committed=newVanilla(f); recover(f); verify(f,committed);
        });
        withFixture(f->{interruptedAfterVanilla(f); Files.delete(f.vanillaFile()); byte[] wal=Files.readAllBytes(f.wal()); rejects(()->recover(f),"missing vanilla with pending intent"); same(f.wal(),wal); same(f.profileFile(),f.before.encode());});
        withFixture(f->{interruptedAfterVanilla(f); Files.write(f.vanillaFile(),vanilla(TX,99)); rejects(()->recover(f),"same receipt but altered vanilla generation"); same(f.profileFile(),f.before.encode());});
        withFixture(f->{interruptedAfterVanilla(f); Files.write(f.data("utopia-antennas.json"),antenna(999)); rejects(()->recover(f),"unrelated last participant"); same(f.profileFile(),f.before.encode());});
        withFixture(f->{interruptedAfterVanilla(f); byte[] bytes=Files.readAllBytes(f.wal()); bytes[10]^=1; Files.write(f.wal(),bytes); rejects(()->recover(f),"WAL corruption"); same(f.profileFile(),f.before.encode());});
        withFixture(f->{Files.delete(f.wal()); rejects(()->recover(f),"missing WAL"); rejects(()->{try(var c=new TransactionCoordinator(f.world,MODE,true)){}},"no implicit rebootstrap");});
        withFixture(f->{try(var c=new TransactionCoordinator(f.world,MODE,false)){ execute(c,f); Files.delete(f.vanillaFile()); ok(c.load(NAME).equals(f.after),"profile survives clean vanilla deletion"); rejects(()->execute(c,f),"no stale retry"); } recover(f); });
        withFixture(f->{try(var c=new TransactionCoordinator(f.world,MODE,false)) { rejects(()->c.commit(TX,ID,PRIOR,f.before,f.after,vanilla(OTHER,3),f.newStores,()->{}),"wrong new receipt"); rejects(()->c.commit(TX,ID,PRIOR,f.before,f.after,f.newVanilla,Map.of(),()->{}),"missing participants"); } verify(f,false);});
        withFixture(f->{Files.writeString(f.data("utopia-market.sha256"),"0".repeat(64)); try(var c=new TransactionCoordinator(f.world,MODE,false)){rejects(()->execute(c,f),"bad market digest");} same(f.vanillaFile(),f.oldVanilla);});
        withFixture(f->{try(var c=new TransactionCoordinator(f.world,MODE,false)){ rejects(()->{try(var other=new TransactionCoordinator(f.world,MODE,false)){}},"exclusive writer"); } });
        withFixture(f->{var p=new PlayerProfile(NAME,1,1000,f.before.journal(),PRIOR,f.before.boundary());try(var c=new TransactionCoordinator(f.world,MODE,false)){ok(c.commit(TX,ID,PRIOR,f.before,p,vanilla(TX,2),Map.of(),()->{})==TransactionCoordinator.Outcome.COMMITTED,"profile-only uses same receipt");ok(c.load(NAME).equals(PlayerProfile.decode(p.encode())),"profile-only revision");}same(f.data("utopia-market.json"),f.oldStores.get(TransactionCoordinator.Store.MARKET));});
        withFixture(f->{int[] n={0};try(var c=new TransactionCoordinator(f.world,MODE,false)){
            rejects(()->c.commit(TX,ID,PRIOR,f.before,f.after,f.newVanilla,f.newStores,()->{n[0]++;same(f.profileFile(),f.after.encode());same(f.vanillaFile(),f.newVanilla);throw new IOException("RAM publish failed");}),"RAM publication failure");
            rejects(()->c.load(NAME),"RAM failure blocks instance");
        }recover(f);verify(f,true);ok(n[0]==1,"startup recovery never replays RAM callback");});
        withFixture(f->{try(var c=new TransactionCoordinator(f.world,MODE,false)){rejects(()->c.commit(TX,ID,OTHER,f.before,f.after,f.newVanilla,f.newStores,()->{}),"live/disk receipt mismatch");}verify(f,false);});
        withFixture(f->{var images=new EnumMap<TransactionCoordinator.Store,byte[]>(f.newStores);images.put(TransactionCoordinator.Store.MARKET,new String(images.get(TransactionCoordinator.Store.MARKET),StandardCharsets.UTF_8).replace(OTHER+"\":\"\"",OTHER+"\":\""+TX+"\"").getBytes(StandardCharsets.UTF_8));try(var c=new TransactionCoordinator(f.world,MODE,false)){rejects(()->c.commit(TX,ID,PRIOR,f.before,f.after,f.newVanilla,images,()->{}),"unrelated market token modified");}verify(f,false);});
        withFixture(f->{var d=Files.createDirectory(f.world.resolve("utopia/backups").resolve(NAME.spelling()));Files.writeString(d.resolve("0-conflict.json"),"bad");try(var c=new TransactionCoordinator(f.world,MODE,false)){rejects(()->execute(c,f),"divergent profile backup preflight");}verify(f,false);});
        System.out.println("TransactionIntegrityProbe PASS: "+assertions+" assertions, 40 commit + 32 recovery failpoints, 13 abrupt child JVM crashes");
    }
}
