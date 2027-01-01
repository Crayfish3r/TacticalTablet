package com.makar.utopia.persistence.player;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** Real detached codecs/coordinator, synthetic game-domain snapshots (no Forge runtime). */
public final class NamedRuntimeProbe {
    private static final UUID A=UUID.fromString("10000000-0000-4000-8000-000000000001"), B=UUID.fromString("10000000-0000-4000-8000-000000000002"), T=UUID.fromString("10000000-0000-4000-8000-000000000003"), O=UUID.fromString("10000000-0000-4000-8000-000000000004"), N=UUID.fromString("10000000-0000-4000-8000-000000000005");
    private static final Nickname ALICE=new Nickname("Alice_01"),BOB=new Nickname("Bob_02");
    private static final TransactionCoordinator.Durability MODE=System.getProperty("os.name").startsWith("Windows")?TransactionCoordinator.Durability.PROCESS_CRASH_ONLY:TransactionCoordinator.Durability.REQUIRE_DIRECTORY_FORCE;
    private static final TransactionCoordinator.Store MARKET=TransactionCoordinator.Store.MARKET,SAFES=TransactionCoordinator.Store.SAFES,ANTENNAS=TransactionCoordinator.Store.ANTENNAS;
    private static int checks;
    @FunctionalInterface interface Action{void run()throws Exception;}
    private static void ok(boolean b,String why){checks++;if(!b)throw new AssertionError(why);}
    private static void reject(Action a,String why)throws Exception{try{a.run();}catch(IOException|IllegalArgumentException ex){checks++;return;}throw new AssertionError("Expected rejection: "+why);}
    private static TypedNbt.Tag c(Map<String,TypedNbt.Tag> m){return TypedNbt.compound(m);}
    private static TypedNbt.Tag num(int type,long x){return new TypedNbt.Tag(type,x);}
    private static TypedNbt.Tag str(String s){return new TypedNbt.Tag(8,s);}
    private static TypedNbt.Tag id(UUID u){return PlayerWalletBackend.uuidTag(u);}
    private static TypedNbt.Tag list(List<TypedNbt.Tag> values){return new TypedNbt.Tag(9,new TypedNbt.Sequence(10,values));}
    private static byte[] gzip(TypedNbt.Tag t)throws IOException{var b=new ByteArrayOutputStream();try(var z=new GZIPOutputStream(b)){z.write(TypedNbt.write(t));}return b.toByteArray();}
    private static byte[] bytes(String s){return s.getBytes(StandardCharsets.UTF_8);}
    private static VerifiedIdentities identities()throws IOException{return new VerifiedIdentities(List.of(new VerifiedIdentities.Binding(A,ALICE,"fixture"),new VerifiedIdentities.Binding(B,BOB,"fixture")));}
    private static PlayerProfile profile(Nickname name,UUID receipt)throws IOException{return PlayerProfile.decode(new PlayerProfile(name,0,500,c(Map.of("opaque",id(O),"rep_HILL",num(3,7))),receipt,c(Map.of())).encode());}
    private static byte[] vanilla(UUID actor,UUID receipt)throws IOException{
        var persisted=new LinkedHashMap<String,TypedNbt.Tag>();persisted.put("foreign",num(4,Long.MAX_VALUE-4));if(receipt!=null)persisted.put(InventoryReceipt.KEY,id(receipt));
        return gzip(c(Map.of("UUID",id(actor),"Inventory",list(List.of(c(Map.of("Slot",num(1,0),"id",str("utopia:fixture"),"Count",num(1,1))))),"ForgeData",c(Map.of("PlayerPersisted",c(persisted))))));
    }
    private static byte[] market(UUID token,int count)throws IOException{
        return NamedOwnership.marketFromLegacy(bytes("{\"next\":{\"goods\":{\"HILL/x/\":{\"count\":"+count+"}},\"orders\":{},\"event\":0,\"pressure\":{\"id\":\""+O+"\",\"owner\":\""+A+"\",\"until\":100,\"lootUntil\":0}},\"walletTokens\":{\""+A+"\":\""+token+"\",\""+B+"\":\"\"}}"),identities());
    }
    private static byte[] safes(long rev)throws IOException{
        var item=c(Map.of("id",str("utopia:fixture"),"Count",num(1,1),"ForgeCaps",c(Map.of("opaque",num(4,Long.MAX_VALUE-7)))));
        var items=new ArrayList<TypedNbt.Tag>();items.add(item);for(int i=1;i<54;i++)items.add(c(Map.of("id",str("minecraft:air"),"Count",num(1,0))));
        var safe=c(Map.of("owner",id(A),"id",id(O),"slot",num(3,1),"revision",num(4,rev),"items",list(items),"breached",num(1,0)));
        var test=c(Map.of("owner",id(NamedOwnership.TEST_UUID),"id",id(B),"slot",num(3,1),"revision",num(4,0),"items",list(items),"breached",num(1,0)));
        return NamedOwnership.safesFromLegacy(gzip(c(Map.of("version",num(3,2),"next",list(List.of(safe,test))))),identities());
    }
    private static byte[] antennas(long until)throws IOException{return NamedOwnership.antennasFromLegacy(bytes("{\"version\":1,\"next\":{\"live\":{\""+O+"\":{\"id\":\""+O+"\",\"owner\":\""+B+"\",\"attempt\":\""+T+"\",\"until\":"+until+"}},\"legacyReturns\":[]}}"),identities());}
    private static void rm(Path p)throws IOException{try(var walk=Files.walk(p)){for(Path f:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    private static Path file(Path w,String name){return w.resolve("data").resolve(name);}
    private static void fixture(Path w)throws Exception{
        Files.createDirectory(w.resolve("data"));Files.createDirectory(w.resolve("playerdata"));
        try(var store=new PlayerDataStore(w)){store.create(profile(ALICE,T));store.create(profile(BOB,null));}
        Files.write(w.resolve("playerdata/"+A+".dat"),vanilla(A,null));Files.write(w.resolve("playerdata/"+B+".dat"),vanilla(B,null));
        byte[] m=market(T,4);Files.write(file(w,"utopia-market.json"),m);Files.write(file(w,"utopia-market.json.bak"),m);Files.writeString(file(w,"utopia-market.sha256"),PlayerDataStore.hash(m));
        Files.write(file(w,"utopia-safes054.dat"),safes(1));Files.write(file(w,"utopia-antennas.json"),antennas(500));
        try(var c=new TransactionCoordinator(w,MODE,true)){ok(c.recover()==TransactionCoordinator.Outcome.NONE,"bootstrap");}
    }
    private static void sameJson(byte[] a,byte[] b,String label)throws IOException{ok(StrictJson.parse(a).equals(StrictJson.parse(b)),label);}
    private static void projection()throws Exception{
        var ids=identities();var m=market(T,4);var s=safes(1);var a=antennas(500);
        sameJson(m,NamedOwnership.marketFromLegacy(NamedStoreProjection.marketToRuntime(m,ids),ids),"market projection reversible");
        ok(InventoryReceipt.compressed(s).equals(InventoryReceipt.compressed(NamedOwnership.safesFromLegacy(NamedStoreProjection.safesToRuntime(s,ids),ids))),"safe typed items preserved");
        sameJson(a,NamedOwnership.antennasFromLegacy(NamedStoreProjection.antennasToRuntime(a,ids),ids),"antenna projection reversible");
        ok(NamedStoreProjection.locator(ids,ALICE.key(),false).equals(A),"name projection");
        ok(NamedStoreProjection.key(ids,NamedOwnership.TEST_UUID,true).equals(NamedOwnership.TEST_OWNER),"reserved test owner");
        reject(()->NamedStoreProjection.locator(ids,"Alice_01",false),"noncanonical key");reject(()->NamedStoreProjection.locator(ids,"unknown",false),"unmapped");reject(()->NamedStoreProjection.locator(ids,NamedOwnership.TEST_OWNER,false),"synthetic owner not a player");
        var rebound=new VerifiedIdentities(List.of(new VerifiedIdentities.Binding(N,ALICE,"fixture rebind"),new VerifiedIdentities.Binding(B,BOB,"fixture")));
        sameJson(m,NamedOwnership.marketFromLegacy(NamedStoreProjection.marketToRuntime(m,rebound),rebound),"durable name independent of projected UUID");
    }
    private static void clean(Path w)throws Exception{
        byte[] oldVanilla=Files.readAllBytes(w.resolve("playerdata/"+A+".dat"));
        try(var coordinator=new TransactionCoordinator(w,MODE,false)){
            var wallet=new PlayerWalletBackend(coordinator,identities());var s=wallet.attach(A,ALICE.spelling());var before=wallet.snapshot(s);
            reject(()->coordinator.checkpoint(MARKET,market(N,5),()->{}),"standalone cannot change receipt");ok(coordinator.usableOnOwnerThread(),"preprepare rejection is idle");
            ok(coordinator.checkpoint(MARKET,market(T,5),()->{try{wallet.snapshot(s);throw new AssertionError("cache readable during global callback");}catch(IOException expected){checks++;}})==TransactionCoordinator.Outcome.COMMITTED,"standalone market");
            ok(coordinator.checkpoint(SAFES,safes(2),()->{})==TransactionCoordinator.Outcome.COMMITTED,"standalone safe");
            ok(coordinator.checkpoint(ANTENNAS,antennas(600),()->{})==TransactionCoordinator.Outcome.COMMITTED,"standalone antenna");
            ok(wallet.snapshot(s).equals(before),"standalone profile unchanged");ok(Arrays.equals(oldVanilla,coordinator.vanillaImage(A)),"standalone vanilla unchanged");
            var globals=Map.of(MARKET,market(N,6),SAFES,safes(3),ANTENNAS,antennas(700));
            var next=wallet.next(before,499,before.journal(),N,globals.keySet());
            ok(wallet.commit(s,N,null,before,next,vanilla(A,N),globals,()->{})==TransactionCoordinator.Outcome.COMMITTED,"one player transaction with all three participants");
            var p=wallet.snapshot(s);ok(p.revision()==1&&p.balanceCents()==499&&N.equals(p.marketReceipt()),"profile advance once");
            ok(N.equals(TypedNbt.uuid(TypedNbt.get(p.journal(),"safeTxn054")))&&N.equals(TypedNbt.uuid(TypedNbt.get(p.journal(),"antennaTxn"))),"one receipt across participants");
            ok(N.equals(InventoryReceipt.read(coordinator.vanillaImage(A),A)),"technical vanilla receipt");
            NamedOwnership.validateWorld(coordinator.allProfiles(),coordinator.marketImage(),coordinator.safeImage(),coordinator.antennaImage());
            wallet.detach(s);
        }
        try(var coordinator=new TransactionCoordinator(w,MODE,false)){ok(coordinator.recover()==TransactionCoordinator.Outcome.NONE,"clean WAL");ok(coordinator.load(ALICE).balanceCents()==499,"restart");}
    }
    private static void interrupted(Path w,int fault)throws Exception{
        Path wal=w.resolve("utopia/transactions/active-v1.wal"), market=file(w,"utopia-market.json");
        byte[] old=Files.readAllBytes(market), next=market(T,8), vanilla=Files.readAllBytes(w.resolve("playerdata/"+A+".dat"));
        try(var c=new TransactionCoordinator(w,MODE,false,(point,path)->{
            if(fault==0&&path.equals(wal)&&point==TransactionCoordinator.Point.BEFORE_MOVE||fault==1&&path.equals(wal)&&point==TransactionCoordinator.Point.AFTER_MOVE||fault>=2&&path.equals(market)&&point==TransactionCoordinator.Point.AFTER_MOVE)throw new IOException("injected standalone fault");
        })){
            reject(()->c.checkpoint(MARKET,next,()->{}),"interrupted checkpoint");ok(!c.usableOnOwnerThread(),"blocked live coordinator");reject(()->c.load(ALICE),"blocked profile read");
        }
        if(fault==3){Files.write(file(w,"utopia-market.json.bak"),market(T,9));try(var c=new TransactionCoordinator(w,MODE,false)){reject(c::recover,"third generation refusal");ok(Arrays.equals(Files.readAllBytes(file(w,"utopia-market.json.bak")),market(T,9)),"third generation untouched");}return;}
        try(var c=new TransactionCoordinator(w,MODE,false)){
            ok(c.recover()==(fault==0?TransactionCoordinator.Outcome.NONE:TransactionCoordinator.Outcome.COMMITTED),"recovery selects durable intent");
            ok(Arrays.equals(c.marketImage(),fault==0?old:next),"mirror/head recovered");ok(Arrays.equals(c.vanillaImage(A),vanilla),"no inventory replay");ok(c.load(ALICE).revision()==0,"no profile replay");ok(c.recover()==TransactionCoordinator.Outcome.NONE,"idempotent recovery");
        }
    }
    private static void safeMigration(Path w,int fault)throws Exception{
        var original=InventoryReceipt.compressed(safes(7));
        var old=((TypedNbt.Sequence)TypedNbt.get(original,"next").value()).elements().get(0);
        var installed=new LinkedHashMap<>(TypedNbt.children(old));
        installed.put("dimension",str("minecraft:overworld"));installed.put("pos",num(4,12345));installed.put("facing",str("east"));
        var packed=new LinkedHashMap<>(TypedNbt.children(old));
        packed.put("items",list(Collections.nCopies(54,c(Map.of()))));packed.put("id",id(T));packed.put("slot",num(3,2));
        byte[] before=gzip(c(Map.of("version",num(3,3),"next",list(List.of(c(installed),c(packed))))));
        Path file=file(w,"utopia-safes054.dat"),backup=file(w,"utopia-safes054.before-v4-"+PlayerDataStore.hash(before)+".dat");
        Files.write(file,before);
        byte[] vanilla=Files.readAllBytes(w.resolve("playerdata/"+A+".dat"));
        try(var coordinator=new TransactionCoordinator(w,MODE,false,(point,path)->{
            if(point==TransactionCoordinator.Point.BEFORE_MOVE&&(fault==0?path.equals(backup):path.equals(file)))
                throw new IOException("injected migration failure");
        })){
            reject(()->coordinator.migrateSafes(identities()),"migration write failed");
            ok(Arrays.equals(before,Files.readAllBytes(file)),"source unchanged on failed write");
        }
        try(var coordinator=new TransactionCoordinator(w,MODE,false)){
            ok(coordinator.recover()==(fault==0?TransactionCoordinator.Outcome.NONE:TransactionCoordinator.Outcome.COMMITTED),"migration redo");
            coordinator.migrateSafes(identities());
            byte[] after=coordinator.safeImage();
            coordinator.migrateSafes(identities());
            ok(NamedOwnership.safeVersion(after)==4&&Arrays.equals(after,coordinator.safeImage()),"v4 idempotence");
            ok(Arrays.equals(before,Files.readAllBytes(backup))&&Arrays.equals(vanilla,coordinator.vanillaImage(A)),"exact backup, offline inventory untouched");
            reject(()->coordinator.checkpoint(SAFES,before,()->{}),"downgrade");
            var rows=((TypedNbt.Sequence)TypedNbt.get(InventoryReceipt.compressed(after),"next").value()).elements();
            installed.remove("slot");
            ok(rows.get(0).equals(c(installed)),"marker, owner, revision, location and opaque ForgeCaps preserved");
            var p=rows.get(1);
            ok(TypedNbt.uuid(TypedNbt.get(p,"id")).equals(NamedOwnership.legacySafeId(T))
                    &&TypedNbt.uuid(TypedNbt.get(p,"token")).equals(T)&&TypedNbt.number(TypedNbt.get(p,"legacySlot"),3)==2,"legacy bearer");
            var runtime=NamedStoreProjection.safesToRuntime(after,identities());
            ok(InventoryReceipt.compressed(after).equals(InventoryReceipt.compressed(NamedOwnership.safesFromLegacy(runtime,identities()))),"v4 named round trip");
            reject(()->NamedOwnership.validateSafes(gzip(c(Map.of("version",num(3,4),"next",list(List.of(p,p)))))),"duplicate ID");
            var duplicate=new LinkedHashMap<>(TypedNbt.children(p));
            duplicate.remove("legacySlot");duplicate.put("id",id(N));
            reject(()->NamedOwnership.validateSafes(gzip(c(Map.of("version",num(3,4),"next",list(List.of(p,c(duplicate))))))),"duplicate token");
            var tooMany=Collections.nCopies(NamedOwnership.SAFE_LIMIT+1,c(Map.of()));
            reject(()->coordinator.checkpoint(SAFES,gzip(c(Map.of("version",num(3,4),"next",list(tooMany)))),()->{}),"capacity");
            ok(coordinator.usableOnOwnerThread()&&Arrays.equals(after,coordinator.safeImage()),"invalid changes rejected before commit");
        }
    }
    public static void main(String[] args)throws Exception{
        for(int i=0;i<2;i++){
            Path w=Files.createTempDirectory("utopia-safes06-");
            try{fixture(w);safeMigration(w,i);}finally{rm(w);}
        }
        projection();for(int i=-1;i<4;i++){Path w=Files.createTempDirectory("utopia-named062-");try{fixture(w);if(i<0)clean(w);else interrupted(w,i);}finally{rm(w);}}
        System.out.println("NamedRuntimeProbe PASS: "+checks+" checks");
    }
}
