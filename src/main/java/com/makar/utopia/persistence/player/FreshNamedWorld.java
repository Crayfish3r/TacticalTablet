package com.makar.utopia.persistence.player;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** Dedicated-server clean-start bootstrap. Old active domain images are archived, never deleted.
 * Stage and verify the new generation before moving any active file; publish activation last.
 * An incomplete preparation before the intent is written is deliberately a startup blocker. */
public final class FreshNamedWorld {
    public static final String BOOTSTRAP_KEY="bootstrap/name-json-v1";
    private static final String WORK="utopia-clean-start-v1", HISTORY="clean-start-history.txt";
    private static final List<String> DOMAINS=List.of("utopia-market.json","utopia-market.json.bak",
            "utopia-market.sha256","utopia-safes054.dat","utopia-antennas.json");
    private static final int LIMIT=32*1024*1024, HISTORY_LIMIT=4*1024*1024;
    private FreshNamedWorld() {}

    private static void require(boolean ok,String message)throws IOException { if(!ok)throw new IOException(message); }
    private static boolean exists(Path p){return Files.exists(p,LinkOption.NOFOLLOW_LINKS);}
    private static void dir(Path p)throws IOException {
        require(Files.isDirectory(p,LinkOption.NOFOLLOW_LINKS)&&p.toRealPath().equals(p),"Unsafe directory: "+p);
    }
    private static void ensure(Path p)throws IOException {if(!exists(p))Files.createDirectory(p);dir(p);}
    private static boolean empty(Path p)throws IOException {dir(p);try(var stream=Files.newDirectoryStream(p)){return !stream.iterator().hasNext();}}
    private static boolean syncDirectory(Path p){
        try(var channel=FileChannel.open(p,StandardOpenOption.READ)){channel.force(true);return true;}
        catch(IOException|RuntimeException ex){return false;}
    }
    private static void sync(Path p,TransactionCoordinator.Durability mode)throws IOException {
        require(syncDirectory(p)||mode==TransactionCoordinator.Durability.PROCESS_CRASH_ONLY,"Directory sync failed: "+p);
    }
    private static void write(Path path,byte[] bytes,TransactionCoordinator.Durability mode)throws IOException {
        dir(path.getParent());require(!exists(path),"Destination already exists: "+path);
        Path temp=Files.createTempFile(path.getParent(),".bootstrap-",".tmp");
        try {
            try(var f=FileChannel.open(temp,StandardOpenOption.WRITE)){var b=ByteBuffer.wrap(bytes);while(b.hasRemaining())f.write(b);f.force(true);}
            require(!exists(path),"Destination appeared: "+path);
            Files.move(temp,path,StandardCopyOption.ATOMIC_MOVE);sync(path.getParent(),mode);
        }finally{Files.deleteIfExists(temp);}
    }
    private static void move(Path source,Path target,TransactionCoordinator.Durability mode)throws IOException {
        dir(source.getParent());dir(target.getParent());require(!exists(target),"Destination exists: "+target);
        Files.move(source,target,StandardCopyOption.ATOMIC_MOVE);sync(source.getParent(),mode);sync(target.getParent(),mode);
    }
    private static String hash(Path p)throws IOException{return PlayerDataStore.hash(PlayerDataStore.read(p,LIMIT));}
    private static void match(Path p,String digest)throws IOException {
        require(digest.equals(hash(p)),"Bootstrap image differs: "+p);
    }
    private static void requireClean(Path world)throws IOException {
        Path players=world.resolve("playerdata");ensure(players);
        require(empty(players),"NAME_JSON automatic bootstrap requires EMPTY playerdata; migrate existing players offline instead");
        Path root=world.resolve("utopia");
        require(!exists(root)||empty(root),"Existing Utopia data without activation: restore or migrate it; automatic reset forbidden");
    }
    private static byte[] history(Path world)throws IOException {
        var ids=new TreeSet<String>();
        for(String sub:List.of("stats","advancements")){
            Path folder=world.resolve(sub);if(!exists(folder))continue;dir(folder);
            try(var entries=Files.newDirectoryStream(folder,"*.json")){
                for(Path f:entries){
                    String n=f.getFileName().toString();
                    try {var id=UUID.fromString(n.substring(0,n.length()-5));
                        require(n.equals(id+".json")&&Files.isRegularFile(f,LinkOption.NOFOLLOW_LINKS),"Invalid vanilla history file: "+f);
                        ids.add(id.toString());require(ids.size()<=100000,"Too many historical UUIDs");
                    }catch(IllegalArgumentException ex){throw new IOException("Invalid vanilla history filename: "+f,ex);}
                }
            }
        }
        return String.join("\n",ids).getBytes(StandardCharsets.US_ASCII);
    }
    /** Only UUIDs whose vanilla history predated this verified clean-start can retain old stats.
     * This is not a name mapping, authentication, or permission to replace a .dat/profile. */
    static boolean allowsHistoricalStats(Path world,UUID id)throws IOException {
        Path p=world.resolve("utopia").resolve(HISTORY);if(!exists(p))return false;
        byte[] raw=PlayerDataStore.read(p,HISTORY_LIMIT);
        return Arrays.asList(new String(raw,StandardCharsets.US_ASCII).split("\n",-1)).contains(id.toString());
    }
    private static byte[] safeImage()throws IOException {
        var root=TypedNbt.compound(Map.of("version",new TypedNbt.Tag(3,4),
                "next",new TypedNbt.Tag(9,new TypedNbt.Sequence(0,List.of()))));
        var out=new ByteArrayOutputStream();try(var gzip=new GZIPOutputStream(out)){gzip.write(TypedNbt.write(root));}return out.toByteArray();
    }
    private static Map<String,byte[]> images()throws IOException {
        byte[] market=StrictJson.encode(Map.of("ownerSchema",1,"walletTokens",Map.of(),"next",Map.of(
                "goods",Map.of(),"orders",Map.of(BOOTSTRAP_KEY,1L),"event",0L,"used",Map.of())));
        byte[] antennas=StrictJson.encode(Map.of("version",2,"next",Map.of("live",Map.of(),"legacyReturns",List.of())));
        return Map.of(DOMAINS.get(0),market,DOMAINS.get(1),market,DOMAINS.get(2),PlayerDataStore.hash(market).getBytes(StandardCharsets.US_ASCII),
                DOMAINS.get(3),safeImage(),DOMAINS.get(4),antennas);
    }
    private static void prepare(Path world,Path work)throws IOException {
        requireClean(world);
        Path data=world.resolve("data");ensure(data);
        var prior=new TreeMap<String,String>();for(String name:DOMAINS){Path p=data.resolve(name);prior.put(name,exists(p)?hash(p):"");}
        byte[] historical=history(world);
        Files.createDirectory(work);Path stage=work.resolve("stage"),archive=work.resolve("previous-data");
        ensure(stage);ensure(archive);ensure(stage.resolve("data"));ensure(stage.resolve("playerdata"));
        var mode=syncDirectory(world)&&syncDirectory(data)&&syncDirectory(work)&&syncDirectory(stage)
                ?TransactionCoordinator.Durability.REQUIRE_DIRECTORY_FORCE:TransactionCoordinator.Durability.PROCESS_CRASH_ONLY;
        var images=images();var hashes=new TreeMap<String,String>();
        for(String name:DOMAINS){byte[] b=images.get(name);write(stage.resolve("data").resolve(name),b,mode);hashes.put(name,PlayerDataStore.hash(b));}
        try(var coordinator=new TransactionCoordinator(stage,mode,true)){
            Path root=stage.resolve("utopia");byte[] mapping=new byte[0];
            write(root.resolve(ActivationManifest.MAPPING),mapping,mode);
            write(root.resolve(HISTORY),historical,mode);
            write(root.resolve(ActivationManifest.MARKER),StrictJson.encode(Map.of("schema",1,"authority","NAME_JSON",
                    "durability",mode.name(),"mappingSha256",PlayerDataStore.hash(mapping),"launcherOnly",true)),mode);
            var manifest=ActivationManifest.readBase(stage);manifest.validate(coordinator);
        }
        sync(stage,mode);sync(work,mode);sync(world,mode);
        write(work.resolve("intent.json"),StrictJson.encode(Map.of("schema",1,"durability",mode.name(),"prior",prior,"next",hashes)),mode);
    }
    private static Map<String,String> digests(Object o,boolean allowEmpty)throws IOException {
        var map=StrictJson.object(o);require(map.keySet().equals(Set.copyOf(DOMAINS)),"Unexpected bootstrap files");
        var result=new TreeMap<String,String>();for(var e:map.entrySet()){String h=StrictJson.string(e.getValue());
            require(allowEmpty&&h.isEmpty()||h.matches("[a-f0-9]{64}"),"Invalid bootstrap digest");result.put(e.getKey(),h);}
        return result;
    }
    /** Resume only the same durable intent. Never erase an existing profile or unrelated image. */
    public static TransactionCoordinator.Durability activate(Path world)throws IOException {
        world=world.toRealPath();requireClean(world);Path work=world.resolve(WORK);
        if(!exists(work))prepare(world,work);
        dir(work);Path stage=work.resolve("stage"),archive=work.resolve("previous-data"),data=world.resolve("data");
        Path intent=work.resolve("intent.json");
        require(exists(intent),"Incomplete clean-start preparation; inspect "+work+" before retrying (no active files moved before intent)");
        dir(stage);dir(archive);dir(data);
        var plan=StrictJson.object(StrictJson.parse(PlayerDataStore.read(intent,8192)));
        StrictJson.keys(plan,"schema","durability","prior","next");require(StrictJson.integer(plan.get("schema"))==1,"Unknown bootstrap intent");
        var mode=TransactionCoordinator.Durability.valueOf(StrictJson.string(plan.get("durability")));
        var prior=digests(plan.get("prior"),true);var next=digests(plan.get("next"),false);
        // Validate the staged profile root and any remaining domain images before publication.
        require(ActivationManifest.present(stage),"Missing staged activation");
        var manifest=ActivationManifest.readBase(stage);require(manifest.durability()==mode,"Bootstrap durability mismatch");
        require(empty(stage.resolve("utopia/players")),"Unexpected staged profiles");
        Path archived=work.resolve("archive-done");
        if(!exists(archived)){
            for(String name:DOMAINS)match(stage.resolve("data").resolve(name),next.get(name));
            for(String name:DOMAINS){Path from=data.resolve(name),to=archive.resolve(name);String h=prior.get(name);
                if(h.isEmpty()){require(!exists(from)&&!exists(to),"Unexpected prior file: "+name);continue;}
                if(exists(to)){match(to,h);require(!exists(from),"Conflicting archive: "+name);}
                else{match(from,h);move(from,to,mode);}
            }
            write(archived,new byte[]{1},mode);
        }
        require(Arrays.equals(PlayerDataStore.read(archived,1),new byte[]{1}),"Invalid archive phase");
        for(String name:DOMAINS){Path saved=archive.resolve(name);String h=prior.get(name);
            if(h.isEmpty())require(!exists(saved),"Unexpected archive image: "+name);else match(saved,h);
        }
        for(String name:DOMAINS){Path from=stage.resolve("data").resolve(name),to=data.resolve(name);String h=next.get(name);
            if(exists(from)){match(from,h);require(!exists(to),"Unexpected live file: "+name);move(from,to,mode);}
            else match(to,h);
        }
        Path root=world.resolve("utopia");if(exists(root)){require(empty(root),"Existing Utopia root");Files.delete(root);sync(world,mode);}
        move(stage.resolve("utopia"),root,mode); // authoritative activation is visible only after all images exist
        return mode;
    }
}
