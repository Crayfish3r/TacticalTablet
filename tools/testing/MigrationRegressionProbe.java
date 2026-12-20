package com.makar.utopia.persistence.player;

import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** Synthetic dedicated-world fixtures, not a Forge game test. */
public final class MigrationRegressionProbe {
    private static final UUID A=UUID.fromString("10000000-0000-4000-8000-000000000001"), B=UUID.fromString("10000000-0000-4000-8000-000000000002"), T=UUID.fromString("10000000-0000-4000-8000-000000000003"), O=UUID.fromString("10000000-0000-4000-8000-000000000004");
    private static final Nickname ALICE=new Nickname("Alice_01"), BOB=new Nickname("Bob_02");
    private static final TransactionCoordinator.Durability MODE=System.getProperty("os.name").startsWith("Windows")?TransactionCoordinator.Durability.PROCESS_CRASH_ONLY:TransactionCoordinator.Durability.REQUIRE_DIRECTORY_FORCE;
    private static int assertions;
    private static void ok(boolean b,String why){assertions++;if(!b)throw new AssertionError(why);}
    @FunctionalInterface interface Action{void run()throws Exception;}
    private static void rejects(Action f,String why)throws Exception{try{f.run();}catch(IOException|IllegalArgumentException ex){assertions++;return;}throw new AssertionError("Expected rejection: "+why);}
    private static TypedNbt.Tag n(int t,long x){return new TypedNbt.Tag(t,x);}
    private static TypedNbt.Tag s(String x){return new TypedNbt.Tag(8,x);}
    private static TypedNbt.Tag uuid(UUID id){return PlayerWalletBackend.uuidTag(id);}
    private static TypedNbt.Tag c(Map<String,TypedNbt.Tag> m){return TypedNbt.compound(m);}
    private static TypedNbt.Tag l(List<TypedNbt.Tag> items){return new TypedNbt.Tag(9,new TypedNbt.Sequence(10,items));}
    private static byte[] gzip(TypedNbt.Tag tag)throws IOException{var b=new ByteArrayOutputStream();try(var z=new GZIPOutputStream(b)){z.write(TypedNbt.write(tag));}return b.toByteArray();}
    private static TypedNbt.Tag player(UUID id,UUID contact,UUID receipt)throws IOException{
        var j=c(Map.of("contacts",c(Map.of(contact.toString(),n(1,1))),"rep_HILL",n(3,5),"opaque",uuid(O),"opaqueLong",n(4,Long.MAX_VALUE-3)));
        var persisted=new LinkedHashMap<String,TypedNbt.Tag>();persisted.put("UtopiaWalletCents",n(4,id.equals(A)?Long.MAX_VALUE-13:500));persisted.put("UtopiaContracts",j);persisted.put("foreign",n(4,42));if(receipt!=null)persisted.put("UtopiaMarketTxn",uuid(receipt));
        var item=c(Map.of("id",s("utopia:player_safe"),"Slot",n(1,0),"Count",n(1,1),"tag",c(Map.of("UtopiaSafeOwner",uuid(id),"UtopiaSafeId",uuid(O))),"ForgeCaps",c(Map.of("opaque",n(4,Long.MAX_VALUE-7)))));
        return c(Map.of("UUID",uuid(id),"Inventory",l(List.of(item)),"EnderItems",l(List.of()),"ForgeCaps",c(Map.of("foreign",s("\u0416"))),"ForgeData",c(Map.of("PlayerPersisted",c(persisted),"foreign",s("unchanged"),"utopiaPendingDeathKit",n(1,1))),"Health",n(2,20)));
    }
    private static void market(Path world,byte[] image)throws IOException{
        var d=world.resolve("data");Files.write(d.resolve("utopia-market.json"),image);Files.write(d.resolve("utopia-market.json.bak"),image);Files.writeString(d.resolve("utopia-market.sha256"),PlayerDataStore.hash(image));
    }
    private static byte[] ledger(String prepared)throws IOException{
        var goods=Map.of("HILL/minecraft:stone/",Map.of("count",7,"tick",0,"passiveTick",0));
        var next=Map.of("goods",goods,"orders",Map.of("fixture",8L),"event",0);
        if(prepared.equals("stable"))return StrictJson.encode(Map.of("next",next,"walletTokens",Map.of(A.toString(),T.toString())));
        var previous=Map.of("goods",goods,"orders",Map.of("fixture",3L),"event",0);
        return StrictJson.encode(Map.of("previous",previous,"next",next,"player",A.toString(),"token",T.toString(),"walletTokens",Map.of(A.toString(),"")));
    }
    static void fixture(Path world,Path mapping,String prepared)throws Exception{
        Files.createDirectory(world);Files.createDirectory(world.resolve("data"));Files.createDirectory(world.resolve("playerdata"));Files.createDirectory(world.resolve("region"));Files.createDirectory(world.resolve("empty"));
        Files.write(world.resolve("level.dat"),gzip(c(Map.of("Data",c(Map.of("LevelName",s("fixture")))))));
        Files.write(world.resolve("session.lock"),new byte[]{1,2,3});Files.write(world.resolve("region/r.0.0.mca"),new byte[]{4,5,6});
        Files.write(world.resolve("playerdata/"+A+".dat"),gzip(player(A,B,prepared.equals("aborted")?null:T)));
        Files.write(world.resolve("playerdata/"+A+".dat_old"),gzip(player(A,B,null)));
        Files.write(world.resolve("playerdata/"+B+".dat"),gzip(player(B,A,null)));
        market(world,ledger(prepared));
        var items=new ArrayList<TypedNbt.Tag>();for(int i=0;i<54;i++)items.add(c(Map.of("id",s("minecraft:air"),"Count",n(1,0))));
        var safe=c(Map.of("owner",uuid(A),"id",uuid(O),"slot",n(3,1),"revision",n(4,7),"items",l(items),"breached",n(1,0)));
        Files.write(world.resolve("data/utopia-safes054.dat"),gzip(c(Map.of("version",n(3,2),"next",l(List.of(safe))))));
        Files.write(world.resolve("data/utopia-antennas.json"),StrictJson.encode(Map.of("version",1,"next",Map.of("live",Map.of(O.toString(),Map.of("id",O.toString(),"owner",B.toString(),"attempt",T.toString())),"legacyReturns",List.of()))));
        Files.writeString(mapping,A+"\t"+ALICE.spelling()+"\tfixture\n"+B+"\t"+BOB.spelling()+"\tfixture\n",StandardCharsets.UTF_8);
    }
    private static void rm(Path p)throws IOException{try(var walk=Files.walk(p)){for(Path f:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    private static void test(Path root,String state)throws Exception{
        var world=root.resolve("legacy");var mapping=root.resolve("identities.tsv");var target=root.resolve("candidate");fixture(world,mapping,state);
        var before=Files.readAllBytes(world.resolve("playerdata/"+A+".dat"));var plan=MigrationCandidate.plan(world,mapping);ok(plan.profiles().size()==2&&plan.vanillaFiles()==2,"profiles");ok(plan.markers()==2,"unresolved item markers counted");
        MigrationCandidate.export(world,mapping,target,MODE);ok(Arrays.equals(before,Files.readAllBytes(world.resolve("playerdata/"+A+".dat"))),"source untouched");ok(Files.exists(world.resolve("playerdata/"+A+".dat_old")),"old preserved");ok(Files.notExists(target.resolve("level.dat")),"not runnable");ok(Files.notExists(target.resolve("playerdata/"+A+".dat_old")),"stale wallet backup not copied into candidate");
        rejects(()->MigrationCandidate.export(world,mapping,target,MODE),"no overwrite");
        try(var coordinator=new TransactionCoordinator(target,MODE,false)){
            ok(coordinator.recover()==TransactionCoordinator.Outcome.NONE,"empty WAL");var p=coordinator.load(ALICE);ok(p.balanceCents()==Long.MAX_VALUE-13,"exact long balance");ok(p.marketReceipt()==null?state.equals("aborted"):p.marketReceipt().equals(T),"legacy receipt");ok(TypedNbt.get(p.boundary(),"utopiaPendingDeathKit").equals(n(1,1)),"boundary");ok(TypedNbt.uuid(TypedNbt.get(p.journal(),"opaque")).equals(O),"unrelated UUID");ok(TypedNbt.children(TypedNbt.get(p.journal(),"contacts")).containsKey(BOB.key()),"contacts");
            var after=InventoryReceipt.compressed(coordinator.vanillaImage(A));var old=InventoryReceipt.compressed(before);for(String key:List.of("Inventory","EnderItems","ForgeCaps","UUID","Health"))ok(TypedNbt.get(after,key).equals(TypedNbt.get(old,key)),"preserved "+key);
            var forge=TypedNbt.get(after,"ForgeData");var persisted=TypedNbt.get(forge,"PlayerPersisted");ok(TypedNbt.children(persisted).keySet().equals(Set.of("foreign")),"wallet removed only in candidate");ok(TypedNbt.get(forge,"foreign").equals(s("unchanged")),"foreign data");ok(TypedNbt.get(forge,"utopiaPendingDeathKit")==null,"boundary removed only in candidate");
            var ledger=StrictJson.object(StrictJson.object(StrictJson.parse(coordinator.marketImage())).get("next"));ok(StrictJson.integer(StrictJson.object(ledger.get("orders")).get("fixture"))==(state.equals("aborted")?3:8),"market selection");
            var wallet=new PlayerWalletBackend(coordinator,VerifiedIdentities.readTsv(mapping));var session=wallet.attach(A,ALICE.spelling());ok(wallet.balance(session)==p.balanceCents(),"session attaches");wallet.detach(session);rejects(()->wallet.balance(session),"stale session");
        }
        try(var coordinator=new TransactionCoordinator(target,MODE,false)){var wallet=new PlayerWalletBackend(coordinator,VerifiedIdentities.readTsv(mapping));var session=wallet.attach(A,ALICE.spelling());ok(wallet.balance(session)==Long.MAX_VALUE-13,"reopen reconnect");wallet.detach(session);}
        var m=world.resolve("data/utopia-market.sha256");var good=Files.readAllBytes(m);Files.writeString(m,"0".repeat(64));rejects(()->MigrationCandidate.plan(world,mapping),"bad digest");Files.write(m,good);
        var dat=world.resolve("playerdata/"+A+".dat");Files.delete(dat);rejects(()->MigrationCandidate.plan(world,mapping),"orphan old/missing receipt");Files.write(dat,before);
        var map=Files.readAllBytes(mapping);Files.writeString(mapping,A+"\tAlice_01\tfixture\n"+B+"\talice_01\tfixture\n");rejects(()->MigrationCandidate.plan(world,mapping),"case collision");Files.write(mapping,map);
        var antenna=world.resolve("data/utopia-antennas.json");var oldA=Files.readAllBytes(antenna);var aa=StrictJson.object(StrictJson.parse(oldA));aa.put("token",T.toString());Files.write(antenna,StrictJson.encode(aa));rejects(()->MigrationCandidate.plan(world,mapping),"prepared antenna blocks");Files.write(antenna,oldA);
    }
    public static void main(String[] args)throws Exception{
        if(args.length==3&&args[0].equals("fixture")){fixture(Path.of(args[1]),Path.of(args[2]),"committed");return;}
        for(String state:List.of("stable","committed","aborted")){Path root=Files.createTempDirectory("utopia04-probe-");try{test(root,state);}finally{rm(root);}}
        System.out.println("MigrationRegressionProbe PASS: "+assertions+" assertions");
    }
}
