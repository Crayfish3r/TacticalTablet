package com.makar.utopia.persistence.player;

import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** Synthetic migrated-world fixtures; no Forge classes or authentication mocks. */
public final class IdentityAdministrationProbe {
    private static final UUID A=UUID.fromString("10000000-0000-4000-8000-000000000001"), B=UUID.fromString("10000000-0000-4000-8000-000000000002"), T=UUID.fromString("10000000-0000-4000-8000-000000000003"), OBJECT=UUID.fromString("10000000-0000-4000-8000-000000000004");
    private static final Nickname ALICE=new Nickname("Alice_01"), BOB=new Nickname("Bob_02"), NEW=new Nickname("AliceNew");
    private static final ProfileAdministration.Operator OP=new ProfileAdministration.Operator("Console",4), LOW=new ProfileAdministration.Operator("Viewer",2);
    private static final TransactionCoordinator.Durability MODE=System.getProperty("os.name").startsWith("Windows")?TransactionCoordinator.Durability.PROCESS_CRASH_ONLY:TransactionCoordinator.Durability.REQUIRE_DIRECTORY_FORCE;
    private static int assertions;
    private static void ok(boolean b,String why){assertions++;if(!b)throw new AssertionError(why);}
    @FunctionalInterface interface Action{void run()throws Exception;}
    private static void rejects(Action f,String why)throws Exception{try{f.run();}catch(IOException|IllegalArgumentException ex){assertions++;return;}throw new AssertionError("Expected rejection: "+why);}
    private static TypedNbt.Tag num(int type,long x){return new TypedNbt.Tag(type,x);}
    private static TypedNbt.Tag str(String s){return new TypedNbt.Tag(8,s);}
    private static TypedNbt.Tag uuid(UUID id){return PlayerWalletBackend.uuidTag(id);}
    private static TypedNbt.Tag compound(Map<String,TypedNbt.Tag> m){return TypedNbt.compound(m);}
    private static TypedNbt.Tag list(List<TypedNbt.Tag> m){return new TypedNbt.Tag(9,new TypedNbt.Sequence(10,m));}
    private static byte[] gzip(TypedNbt.Tag t)throws IOException{var b=new ByteArrayOutputStream();try(var z=new GZIPOutputStream(b)){z.write(TypedNbt.write(t));}return b.toByteArray();}
    private static byte[] bytes(String s){return s.getBytes(StandardCharsets.UTF_8);}
    private static VerifiedIdentities identities()throws IOException{return new VerifiedIdentities(List.of(new VerifiedIdentities.Binding(A,ALICE,"verified fixture"),new VerifiedIdentities.Binding(B,BOB,"verified fixture")));}
    private static PlayerProfile profile(Nickname name,UUID contact,UUID receipt)throws IOException{return PlayerProfile.decode(new PlayerProfile(name,0,500,compound(Map.of("contacts",compound(Map.of(contact.toString(),num(1,1))),"rep_HILL",num(3,5),"opaque",uuid(OBJECT))),receipt,compound(Map.of())).encode());}
    private static byte[] legacyMarket(){return bytes("{\"next\":{\"goods\":{\"HILL/x/\":{\"count\":4}},\"orders\":{},\"event\":0,\"pressure\":{\"id\":\""+OBJECT+"\",\"owner\":\""+A+"\",\"until\":100,\"lootUntil\":0}},\"walletTokens\":{\""+A+"\":\""+T+"\",\""+B+"\":\"\"}}");}
    private static byte[] legacySafe()throws IOException{
        var item=compound(Map.of("id",str("utopia:fixture"),"Count",num(1,1),"ForgeCaps",compound(Map.of("opaque",num(4,Long.MAX_VALUE-2)))));
        var items=new ArrayList<TypedNbt.Tag>();items.add(item);for(int i=1;i<54;i++)items.add(compound(Map.of("id",str("minecraft:air"),"Count",num(1,0))));
        var s=compound(Map.of("owner",uuid(A),"id",uuid(OBJECT),"slot",num(3,1),"revision",num(4,8),"items",list(items),"breached",num(1,0)));
        var test=compound(Map.of("owner",uuid(NamedOwnership.TEST_UUID),"id",uuid(B),"slot",num(3,1),"revision",num(4,1),"items",list(items),"breached",num(1,0)));
        return gzip(compound(Map.of("version",num(3,2),"next",list(List.of(s,test)))));
    }
    private static byte[] legacyAntenna(){return bytes("{\"version\":1,\"next\":{\"live\":{\""+OBJECT+"\":{\"id\":\""+OBJECT+"\",\"owner\":\""+B+"\",\"attempt\":\""+T+"\",\"until\":500}},\"legacyReturns\":[]}}");}
    private static byte[] vanilla(UUID id)throws IOException{return gzip(compound(Map.of("UUID",uuid(id),"Inventory",list(List.of(compound(Map.of("Slot",num(1,0),"Count",num(1,2),"id",str("utopia:fixture"),"ForgeCaps",compound(Map.of("opaque",num(4,Long.MAX_VALUE-7))))))),"ForgeData",compound(Map.of("foreign",str("unchanged"),"PlayerPersisted",compound(Map.of("foreign",num(4,42))))),"Health",num(2,20))));}
    private static void rm(Path p)throws IOException{try(var walk=Files.walk(p)){for(Path f:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    private record Fixture(Path world,VerifiedIdentities ids,PlayerProfile alice,PlayerProfile bob,byte[] market,byte[] safe,byte[] antenna,byte[] vanilla){}
    private static Fixture fixture(Path w)throws Exception{
        var ids=identities();var a=NamedOwnership.profileFromLegacy(profile(ALICE,B,T),ids);var b=NamedOwnership.profileFromLegacy(profile(BOB,A,null),ids);
        var m=NamedOwnership.marketFromLegacy(legacyMarket(),ids);var s=NamedOwnership.safesFromLegacy(legacySafe(),ids);var n=NamedOwnership.antennasFromLegacy(legacyAntenna(),ids);var v=vanilla(A);
        NamedOwnership.validateWorld(List.of(a,b),m,s,n);
        Files.createDirectory(w.resolve("data"));Files.createDirectory(w.resolve("playerdata"));try(var store=new PlayerDataStore(w)){store.create(a);store.create(b);}
        Files.write(w.resolve("playerdata/"+A+".dat"),v);Files.write(w.resolve("playerdata/"+B+".dat"),vanilla(B));
        Files.write(w.resolve("data/utopia-market.json"),m);Files.write(w.resolve("data/utopia-market.json.bak"),m);Files.writeString(w.resolve("data/utopia-market.sha256"),PlayerDataStore.hash(m));Files.write(w.resolve("data/utopia-safes054.dat"),s);Files.write(w.resolve("data/utopia-antennas.json"),n);
        try(var c=new TransactionCoordinator(w,MODE,true)){ok(c.recover()==TransactionCoordinator.Outcome.NONE,"bootstrap");}
        return new Fixture(w,ids,a,b,m,s,n,v);
    }
    private static ProfileAdministration admin(PlayerWalletBackend w){return new ProfileAdministration(w,(orders,before,after,now)->orders.put("fixtureCashDelta",Math.abs(after-before)));}
    private static void conversion()throws Exception{
        var ids=identities();rejects(()->new VerifiedIdentities(List.of(new VerifiedIdentities.Binding(A,ALICE,"ok"),new VerifiedIdentities.Binding(B,new Nickname("ALICE_01"),"ok"))),"case collision");
        rejects(()->ids.verifySession(A,"alice_01"),"canonical spelling");rejects(()->ids.verifySession(A,BOB.spelling()),"wrong identity");rejects(()->ids.byId(OBJECT),"unknown mapping");
        var p=NamedOwnership.profileFromLegacy(profile(ALICE,B,T),ids);ok(TypedNbt.children(TypedNbt.get(p.journal(),"contacts")).containsKey(BOB.key()),"contacts name");ok(TypedNbt.uuid(TypedNbt.get(p.journal(),"opaque")).equals(OBJECT),"opaque UUID unchanged");
        var item=compound(Map.of("UtopiaSafeOwner",uuid(A),"UtopiaSafeId",uuid(OBJECT),"other",uuid(B)));var changed=NamedOwnership.ownerFieldFromLegacy(item,"UtopiaSafeOwner",ids);ok(NamedOwnership.owns(changed,"UtopiaSafeOwner",ALICE),"item owner");ok(TypedNbt.uuid(TypedNbt.get(changed,"UtopiaSafeId")).equals(OBJECT),"item id unchanged");ok(TypedNbt.uuid(TypedNbt.get(changed,"other")).equals(B),"foreign UUID unchanged");rejects(()->NamedOwnership.ownerFieldFromLegacy(item,"other",ids),"unclassified field");
        var m=NamedOwnership.marketFromLegacy(legacyMarket(),ids);ok(NamedOwnership.marketTokens(m).get(ALICE.key()).equals(T.toString()),"market receipt preserved");var s=NamedOwnership.safesFromLegacy(legacySafe(),ids);var seq=(TypedNbt.Sequence)TypedNbt.get(InventoryReceipt.compressed(s),"next").value();ok(TypedNbt.get(seq.elements().get(0),"owner").value().equals(ALICE.key()),"safe owner name");ok(TypedNbt.get(seq.elements().get(1),"owner").value().equals(NamedOwnership.TEST_OWNER),"synthetic namespace");ok(TypedNbt.uuid(TypedNbt.get(seq.elements().get(0),"id")).equals(OBJECT),"safe id");
        var a=NamedOwnership.antennasFromLegacy(legacyAntenna(),ids);ok(new String(a,StandardCharsets.UTF_8).contains(BOB.key()),"antenna owner name");ok(new String(a,StandardCharsets.UTF_8).contains(T.toString()),"attempt kept");
        var b=NamedOwnership.profileFromLegacy(profile(BOB,A,null),ids);rejects(()->NamedOwnership.validateWorld(List.of(p),m,s,a),"missing offline owner");
        var plan=NamedOwnership.previewRename(ALICE,NEW,List.of(p,b),m,s,a);ok(plan.profiles().get(0).username().equals(NEW),"rename profile");ok(plan.profiles().get(0).revision()==1&&plan.profiles().get(1).revision()==1,"revisions");ok(TypedNbt.children(TypedNbt.get(plan.profiles().get(1).journal(),"contacts")).containsKey(NEW.key()),"incoming link");ok(NamedOwnership.marketTokens(plan.market()).containsKey(NEW.key()),"receipt renamed");ok(!NamedOwnership.marketTokens(plan.market()).containsKey(ALICE.key()),"old receipt key removed");rejects(()->NamedOwnership.previewRename(ALICE,BOB,List.of(p,b),m,s,a),"occupied rename");
        rejects(()->NamedOwnership.previewRename(ALICE,new Nickname("ALICE_01"),List.of(p,b),m,s,a),"case-only rename");
        for(String bad:List.of("-1","1.001","1e2","1,2","NaN","92233720368547758.08","+1"))rejects(()->ProfileAdministration.parseCents(bad),"amount "+bad);
        ok(ProfileAdministration.parseCents("92233720368547758.07")==Long.MAX_VALUE,"exact maximum");ok(ProfileAdministration.parseCents("0.01")==1,"one cent");
    }
    private static void administrative(Fixture f)throws Exception{
        try(var c=new TransactionCoordinator(f.world,MODE,false)){
            var wallet=new PlayerWalletBackend(c,f.ids);var a=admin(wallet);rejects(()->a.info(LOW,ALICE),"private info");rejects(()->a.balance(LOW,ALICE,1,"unauthorized"),"private mutation");
            var session=wallet.attach(A,ALICE.spelling());ok(wallet.balance(session)==500,"session balance");rejects(()->wallet.attach(A,ALICE.spelling()),"duplicate session");rejects(()->a.balance(OP,ALICE,900,"online"),"online mutation blocked");wallet.detach(session);rejects(()->wallet.snapshot(session),"stale session");
            a.backup(OP,ALICE);a.backup(OP,ALICE);ok(a.info(OP,new Nickname("ALICE_01")).balanceCents()==500,"case-insensitive lookup");
            var txn=a.balance(OP,ALICE,901,"fixture balance");var p=c.load(ALICE);ok(p.balanceCents()==901&&p.revision()==1&&p.marketReceipt().equals(txn),"committed balance+receipt");ok(NamedOwnership.marketTokens(c.marketImage()).get(ALICE.key()).equals(txn.toString()),"market receipt");ok(InventoryReceipt.read(c.vanillaImage(A),A).equals(txn),"inventory commit receipt");ok(TypedNbt.get(InventoryReceipt.compressed(f.vanilla),"Inventory").equals(TypedNbt.get(InventoryReceipt.compressed(c.vanillaImage(A)),"Inventory")),"inventory/caps unchanged");
            a.reputation(OP,ALICE,"HILL",Integer.MAX_VALUE,"fixture rep");ok(a.info(OP,ALICE).reputation().get("HILL")==Integer.MAX_VALUE,"reputation exact");ok(c.load(ALICE).balanceCents()==901,"balance unchanged");ok(a.audit(OP).pending()==0,"audit complete");ok(a.rename(OP,ALICE,NEW).profilesChanged()==2,"rename preview");ok(!a.rename(OP,ALICE,NEW).executable(),"rename nonexecuting");
            rejects(()->a.reputation(OP,ALICE,"EDIK",1,"wrong station"),"station");rejects(()->a.balance(OP,ALICE,901,"repeat"),"no-op");rejects(()->a.balance(OP,ALICE,1,""),"reason required");
            Files.delete(f.world.resolve("playerdata/"+B+".dat"));rejects(()->a.balance(OP,BOB,501,"missing baseline"),"missing vanilla");ok(c.load(BOB).balanceCents()==500,"missing baseline no reset");
        }
    }
    private static void interrupted(Fixture f,boolean after)throws Exception{
        Path vanilla=f.world.resolve("playerdata/"+A+".dat");
        try(var c=new TransactionCoordinator(f.world,MODE,false,(point,path)->{if(path.equals(vanilla)&&point==(after?TransactionCoordinator.Point.AFTER_MOVE:TransactionCoordinator.Point.BEFORE_MOVE))throw new IOException("injected");})){
            var a=admin(new PlayerWalletBackend(c,f.ids));rejects(()->a.balance(OP,ALICE,700,"fault"),"failure");rejects(()->c.load(ALICE),"blocked live instance");
        }
        try(var c=new TransactionCoordinator(f.world,MODE,false)){
            ok(c.recover()==(after?TransactionCoordinator.Outcome.COMMITTED:TransactionCoordinator.Outcome.ABORTED),"WAL recovery outcome");var a=admin(new PlayerWalletBackend(c,f.ids));ok(a.audit(OP).pending()==1,"audit pending");rejects(()->a.balance(OP,ALICE,800,"blocked"),"unresolved audit");ok(a.recoverAudit(OP)==1,"audit recovered");ok(a.audit(OP).pending()==0,"audit closed");ok(a.info(OP,ALICE).balanceCents()==(after?700:500),"recovered balance");ok(a.recoverAudit(OP)==0,"audit idempotent");
        }
    }
    public static void main(String[] args)throws Exception{
        conversion();for(int i=0;i<3;i++){Path w=Files.createTempDirectory("utopia-stage03-");try{var f=fixture(w);if(i==0)administrative(f);else interrupted(f,i==2);}finally{rm(w);}}
        System.out.println("IdentityAdministrationProbe PASS: "+assertions+" assertions");
    }
}
