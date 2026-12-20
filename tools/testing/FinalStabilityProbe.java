package com.makar.utopia.persistence.player;

import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** Synthetic detached fixtures, never a Forge game acceptance claim. */
public final class FinalStabilityProbe {
    private static final UUID ID=UUID.fromString("10000000-0000-4000-8000-000000000001"), TX=UUID.fromString("10000000-0000-4000-8000-000000000002");
    private static final Nickname NAME=new Nickname("ZumaTest");
    private static final TransactionCoordinator.Durability MODE=System.getProperty("os.name").startsWith("Windows")?TransactionCoordinator.Durability.PROCESS_CRASH_ONLY:TransactionCoordinator.Durability.REQUIRE_DIRECTORY_FORCE;
    private static int checks;
    @FunctionalInterface interface Action{void run()throws Exception;}
    private static void ok(boolean b,String why){checks++;if(!b)throw new AssertionError(why);}
    private static void rejects(Action f,String why)throws Exception{try{f.run();}catch(IOException ex){checks++;return;}throw new AssertionError("Expected rejection: "+why);}
    private static TypedNbt.Tag compound(Map<String,TypedNbt.Tag> m){return TypedNbt.compound(m);}
    private static TypedNbt.Tag emptyList(){return new TypedNbt.Tag(9,new TypedNbt.Sequence(10,List.of()));}
    private static byte[] gzip(TypedNbt.Tag t)throws IOException{var b=new ByteArrayOutputStream();try(var z=new GZIPOutputStream(b)){z.write(TypedNbt.write(t));}return b.toByteArray();}
    static void fixture(Path world,Path mapping)throws IOException{
        Files.createDirectory(world);var d=Files.createDirectory(world.resolve("data"));Files.createDirectory(world.resolve("playerdata"));
        Files.createDirectory(world.resolve("region"));Files.writeString(world.resolve("region/r.0.0.mca"),"synthetic map bytes");
        Files.write(world.resolve("level.dat"),gzip(compound(Map.of("Data",compound(Map.of())))));
        var market=StrictJson.encode(Map.of("next",Map.of("goods",Map.of("HILL/utopia:hardtack/",Map.of("count",4,"tick",0,"passiveTick",0)),"orders",Map.of(),"event",0,"used",Map.of()),"walletTokens",Map.of()));
        Files.write(d.resolve("utopia-market.json"),market);Files.write(d.resolve("utopia-market.json.bak"),market);Files.writeString(d.resolve("utopia-market.sha256"),PlayerDataStore.hash(market),StandardCharsets.US_ASCII);
        Files.write(d.resolve("utopia-safes054.dat"),gzip(compound(Map.of("version",new TypedNbt.Tag(3,2L),"next",emptyList()))));
        Files.write(d.resolve("utopia-antennas.json"),StrictJson.encode(Map.of("version",1,"next",Map.of("live",Map.of(),"legacyReturns",List.of()))));
        Files.writeString(mapping,ID+"\t"+NAME.spelling()+"\tverified fixture\n",StandardCharsets.UTF_8);
    }
    private static byte[] vanilla(Map<String,TypedNbt.Tag> persisted)throws IOException{
        return gzip(compound(Map.of("UUID",PlayerWalletBackend.uuidTag(ID),"Inventory",emptyList(),"ForgeData",compound(Map.of("foreign",new TypedNbt.Tag(4,42L),"PlayerPersisted",compound(persisted))))));
    }
    public static void main(String[] args)throws Exception{
        if(args.length==3&&args[0].equals("fixture")){fixture(Path.of(args[1]),Path.of(args[2]));return;}
        Path root=Files.createTempDirectory("utopia064-stability-").toRealPath();try{
            Path world=root.resolve("world"),mapping=root.resolve("map.tsv");fixture(world,mapping);
            FreshWorldTool.main(new String[]{world.toString(),mapping.toString(),"1000",MODE.name()});
            var manifest=ActivationManifest.read(world);ok(manifest.identities().byId(ID).nickname().equals(NAME),"fresh verified identity");
            try(var c=new TransactionCoordinator(world,MODE,false)){
                ok(c.recover()==TransactionCoordinator.Outcome.NONE,"empty fresh WAL");
                ok(manifest.validate(c).size()==1,"one admitted profile");var p=c.load(NAME);
                ok(p.revision()==0&&p.balanceCents()==1000&&TypedNbt.children(p.journal()).isEmpty(),"clean profile");
                Path file=world.resolve("playerdata/"+ID+".dat"),old=file.resolveSibling(file.getFileName()+"_old");
                ok(Files.notExists(file),"no invented playerdata");ActivationManifest.requireBaseline(world,p,ID);checks++;
                Files.write(old,vanilla(Map.of()));rejects(()->ActivationManifest.requireBaseline(world,p,ID),"no old fallback even with ticket");Files.delete(old);
                ok(EnrollmentTicket.consume(world,NAME.spelling(),ID,MODE==TransactionCoordinator.Durability.REQUIRE_DIRECTORY_FORCE),"burn before baseline");
                rejects(()->ActivationManifest.requireBaseline(world,p,ID),"missing after ticket burned");
                Files.writeString(file,"corrupt");rejects(()->ActivationManifest.requireBaseline(world,p,ID),"corrupt existing baseline");
                Files.write(file,vanilla(Map.of()));ActivationManifest.requireBaseline(world,p,ID);checks++;
                Files.write(file,vanilla(Map.of("UtopiaWalletCents",new TypedNbt.Tag(4,1000L))));rejects(()->ActivationManifest.requireBaseline(world,p,ID),"legacy authority rejected");
                Files.write(file,vanilla(Map.of(InventoryReceipt.KEY,PlayerWalletBackend.uuidTag(TX))));rejects(()->ActivationManifest.requireBaseline(world,p,ID),"revision zero cannot have transaction receipt");
                var progressed=new PlayerProfile(NAME,1,p.balanceCents(),p.journal(),null,p.boundary());ActivationManifest.requireBaseline(world,progressed,ID);checks++;
                Files.write(file,vanilla(Map.of()));rejects(()->ActivationManifest.requireBaseline(world,progressed,ID),"progressed profile cannot use unreceipted inventory");
                Files.delete(file);rejects(()->ActivationManifest.requireBaseline(world,progressed,ID),"missing progressed profile retains JSON");ok(c.load(NAME).balanceCents()==1000,"profile not reset");
            }
            Path populated=root.resolve("populated"),map2=root.resolve("map2.tsv");fixture(populated,map2);Files.write(populated.resolve("playerdata/"+ID+".dat"),vanilla(Map.of()));
            rejects(()->FreshWorldTool.main(new String[]{populated.toString(),map2.toString(),"1000",MODE.name()}),"populated map requires migration");
            ok(!ActivationManifest.present(populated),"no published authority on rejection");
            System.out.println("FinalStabilityProbe PASS: "+checks+" checks (detached, not Forge)");
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
