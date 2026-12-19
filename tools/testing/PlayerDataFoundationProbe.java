package com.makar.utopia.persistence.player;

import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.GZIPOutputStream;

public final class PlayerDataFoundationProbe {
    private static int checks;
    private static void check(boolean yes)throws Exception{checks++;if(!yes)throw new AssertionError("check "+checks);}
    @FunctionalInterface interface Action{void run()throws Exception;}
    private static void rejects(Action a)throws Exception{checks++;try{a.run();}catch(IOException|IllegalArgumentException ex){return;}throw new AssertionError("Unexpected success #"+checks);}
    private static TypedNbt.Tag t(int type,Object v){return new TypedNbt.Tag(type,v);}
    private static TypedNbt.Tag c(Map<String,TypedNbt.Tag> v){return TypedNbt.compound(v);}
    private static TypedNbt.Tag u(UUID u){return t(11,List.of((long)(int)(u.getMostSignificantBits()>>>32),(long)(int)u.getMostSignificantBits(),(long)(int)(u.getLeastSignificantBits()>>>32),(long)(int)u.getLeastSignificantBits()));}
    private static PlayerProfile profile(String name,long rev,long balance,TypedNbt.Tag j){return new PlayerProfile(new Nickname(name),rev,balance,j,null,c(Map.of()));}
    private static void gzip(Path path,TypedNbt.Tag tag)throws Exception{try(var out=new GZIPOutputStream(Files.newOutputStream(path))){out.write(TypedNbt.write(tag));}}
    private static byte[] utf(String s){return s.getBytes(StandardCharsets.UTF_8);}
    public static void main(String[] args)throws Exception{
        for(String n:List.of("../foo","abc/def","foo\\bar","..","a","CON","nul","COM1","Lpt9","José","Nick."," Nick","01234567890123456"))rejects(()->new Nickname(n));
        check(new Nickname("NiCk_01").key().equals("nick_01"));
        var j=c(Map.ofEntries(Map.entry("byte",t(1,-128L)),Map.entry("short",t(2,32767L)),Map.entry("int",t(3,-2147483648L)),Map.entry("long",t(4,Long.MIN_VALUE)),Map.entry("float",t(5,"7fc00001")),Map.entry("double",t(6,"8000000000000000")),Map.entry("bytes",t(7,List.of(-128L,0L,127L))),Map.entry("string",t(8,"Юникод \u0000 \ud800 \ud83d\ude00 \\\"")),Map.entry("list",t(9,new TypedNbt.Sequence(4,List.of(t(4,Long.MAX_VALUE),t(4,9007199254740993L))))),Map.entry("emptyList",t(9,new TypedNbt.Sequence(8,List.of()))),Map.entry("compound",c(Map.of("legacy",t(8,"keep")))),Map.entry("ints",t(11,List.of(1L,-1L))),Map.entry("longs",t(12,List.of(Long.MIN_VALUE,Long.MAX_VALUE)))));
        var p=profile("NiCk_01",0,Long.MAX_VALUE,j);byte[] encoded=p.encode();check(p.equals(PlayerProfile.decode(encoded)));check(j.equals(TypedNbt.read(TypedNbt.write(j))));
        Random random=new Random(56);for(int i=0;i<1000;i++){long v=random.nextLong();var x=profile("Player01",i,random.nextLong()&Long.MAX_VALUE,c(Map.of("unknown",t(4,v),"double",t(6,String.format(Locale.ROOT,"%016x",v)))));check(x.equals(PlayerProfile.decode(x.encode())));check(x.journal().equals(TypedNbt.read(TypedNbt.write(x.journal()))));}
        String s=new String(encoded,StandardCharsets.UTF_8);for(String invalid:List.of("",s.substring(0,s.length()-4),s+" false",s.replace("\"schemaVersion\": 1","\"schemaVersion\": 2"),s.replace("\"schemaVersion\": 1","\"schemaVersion\": 1, \"schemaVersion\": 1"),s.replace("9223372036854775807","9223372036854775808"),s.replace("\"revision\": 0","\"revision\": -1"),s.replace("\"revision\": 0","\"revision\": 0.1"),s.replace("\"username\": \"NiCk_01\"","\"username\": \"../bad\"")))rejects(()->PlayerProfile.decode(utf(invalid)));
        rejects(()->StrictJson.parse(new byte[]{(byte)0xff}));rejects(()->StrictJson.parse(utf("{\"x\":null,\"x\":1}")));rejects(()->StrictJson.parse(utf("[01]")));rejects(()->StrictJson.parse(utf("[1,]")));rejects(()->StrictJson.parse(utf("\"\\uＦＦＦＦ\"")));rejects(()->StrictJson.parse(utf("[".repeat(200)+"]".repeat(200))));
        rejects(()->TypedNbt.read(Arrays.copyOf(TypedNbt.write(j),10)));rejects(()->TypedNbt.read(new byte[]{10,0,0,9,0,1,65,0,0,0,0,1,0}));
        Path world=Files.createTempDirectory("utopia-foundation-");try{
            Path target=world.resolve("utopia/players/NiCk_01.json");
            try(var store=new PlayerDataStore(world)){
                rejects(()->store.load(new Nickname("Unknown")));store.create(p);check(store.load(new Nickname("nick_01")).equals(p));rejects(()->store.create(profile("nick_01",0,1,j)));rejects(()->new PlayerDataStore(world));
                var next=profile("NiCk_01",1,42,j);store.save(0,next);check(store.load(p.username()).equals(next));rejects(()->store.save(0,next));rejects(()->store.save(1,profile("nick_01",2,0,j)));
                try(var files=Files.list(world.resolve("utopia/backups/NiCk_01"))){Path b=files.findFirst().orElseThrow();check(PlayerProfile.decode(Files.readAllBytes(b)).equals(p));}
                Files.writeString(target,"{}");rejects(()->store.save(1,profile("NiCk_01",2,1,j)));store.unload(p.username());rejects(()->store.load(p.username()));
                Files.write(target,next.encode());store.load(p.username());
            }
            for(var point:List.of(PlayerDataStore.Point.BEFORE_FORCE,PlayerDataStore.Point.BEFORE_MOVE)){
                try(var store=new PlayerDataStore(world,(where,path)->{if(where==point&&path.equals(target))throw new IOException("Injected failure");})){
                    var old=store.load(p.username());rejects(()->store.save(1,profile("NiCk_01",2,123,j)));check(store.load(p.username()).equals(old));check(PlayerProfile.decode(Files.readAllBytes(target)).equals(old));
                }
            }
            try(var store=new PlayerDataStore(world,(where,path)->{if(where==PlayerDataStore.Point.AFTER_MOVE&&path.equals(target))throw new IOException("Directory sync failure");})){check(!store.save(1,profile("NiCk_01",2,123,j)).directorySynced());check(store.load(p.username()).balanceCents()==123);check(PlayerProfile.decode(Files.readAllBytes(target)).revision()==2);}
            Path other=target.resolveSibling("nick_01.json");if(!Files.exists(other)){Files.copy(target,other);try(var store=new PlayerDataStore(world)){rejects(()->store.load(p.username()));}Files.delete(other);}
            Path link=target.resolveSibling("Other01.json");try{Files.createSymbolicLink(link,target);try(var store=new PlayerDataStore(world)){rejects(()->store.load(new Nickname("Other01")));}Files.delete(link);}catch(UnsupportedOperationException|FileSystemException ignored){System.out.println("Symlink test unavailable on this provider");}
            Files.delete(target);try(var store=new PlayerDataStore(world)){rejects(()->store.load(p.username()));rejects(()->store.create(p));}
        }finally{remove(world);}
        Path legacy=Files.createTempDirectory("utopia-migration-");try{
            Path players=Files.createDirectory(legacy.resolve("playerdata")),data=Files.createDirectory(legacy.resolve("data"));Path map=legacy.resolve("mapping.tsv");UUID id=UUID.randomUUID(),receipt=UUID.randomUUID();
            var root=c(Map.of("UUID",u(id),"Inventory",t(9,new TypedNbt.Sequence(10,List.of())),"ForgeData",c(Map.of("OtherMod",t(8,"private"),"PlayerPersisted",c(Map.of("UtopiaWalletCents",t(4,9007199254740993L),"UtopiaContracts",j,"UtopiaMarketTxn",u(receipt),"OtherMod",t(8,"private")))))));
            Path dat=players.resolve(id+".dat");gzip(dat,root);Files.writeString(map,id+"\tPlayer01\tlauncher export verified\n");
            var migrated=PlayerProfile.fromLegacy(new Nickname("Player01"),id,root).orElseThrow();check(migrated.journal().equals(j));check(migrated.balanceCents()==9007199254740993L);check(!new String(migrated.encode(),StandardCharsets.UTF_8).contains("OtherMod"));
            byte[] market=utf("{\"next\":{},\"walletTokens\":{\""+id+"\":\""+receipt+"\"}}");Path f=data.resolve("utopia-market.json"),b=data.resolve("utopia-market.json.bak"),h=data.resolve("utopia-market.sha256");Files.write(f,market);Files.write(b,market);Files.writeString(h,PlayerDataStore.hash(market));
            var first=MigrationDryRun.inspect(legacy,map);check(first.ok());check(first.candidates()==1);check(first.equals(MigrationDryRun.inspect(legacy,map)));check(!Files.exists(legacy.resolve("utopia")));
            byte[] prepared=utf("{\"next\":{},\"previous\":{},\"player\":\""+id+"\",\"token\":\""+receipt+"\",\"walletTokens\":{\""+id+"\":\"\"}}");Files.write(f,prepared);Files.write(b,prepared);Files.writeString(h,PlayerDataStore.hash(prepared));check(MigrationDryRun.inspect(legacy,map).ok());check(Arrays.equals(Files.readAllBytes(f),prepared));
            Files.write(f,market);Files.write(b,market);Files.writeString(h,"bad");check(!MigrationDryRun.inspect(legacy,map).ok());Files.writeString(h,PlayerDataStore.hash(market));
            Files.writeString(map,id+"\tPlayer01\tverified\n"+UUID.randomUUID()+"\tplayer01\tverified\n");rejects(()->MigrationDryRun.inspect(legacy,map));Files.writeString(map,id+"\tPlayer01\tverified\n");
            Files.delete(dat);check(!MigrationDryRun.inspect(legacy,map).ok());check(!Files.exists(legacy.resolve("utopia")));
        }finally{remove(legacy);}
        System.out.println("PlayerDataFoundationProbe PASS: "+checks+" checks");
    }
    private static void remove(Path root)throws IOException{try(var walk=Files.walk(root)){for(Path p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
}
