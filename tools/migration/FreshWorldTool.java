package com.makar.utopia.persistence.player;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Only unpublished staging copies of an initialized, player-free legacy map.
 * No economy reset: the actual seeded legacy stores are converted, not synthesized. */
public final class FreshWorldTool {
    private static void require(boolean ok,String message)throws IOException{if(!ok)throw new IOException(message);}
    private static void empty(Path dir,boolean create)throws IOException{
        if(Files.notExists(dir,LinkOption.NOFOLLOW_LINKS)){if(create)Files.createDirectory(dir);return;}
        require(Files.isDirectory(dir,LinkOption.NOFOLLOW_LINKS)&&dir.toRealPath().equals(dir),"Unsafe directory: "+dir);
        try(var files=Files.newDirectoryStream(dir)){require(!files.iterator().hasNext(),"Existing data in "+dir+"; use migration, not fresh");}
    }
    private static void writeNew(Path p,byte[] b)throws IOException{Files.write(p,b,StandardOpenOption.CREATE_NEW);}
    private static void replace(Path p,byte[] b)throws IOException{Files.write(p,b,StandardOpenOption.TRUNCATE_EXISTING,StandardOpenOption.WRITE);}
    public static void main(String[] args)throws Exception{
        if(args.length!=4)throw new IllegalArgumentException("FreshWorldTool STAGING_WORLD MAPPING CENTS DURABILITY");
        Path world=Path.of(args[0]).toRealPath(), mapping=Path.of(args[1]).toRealPath();long cents=Long.parseLong(args[2]);
        require(cents>=0,"Negative starting balance");var mode=TransactionCoordinator.Durability.valueOf(args[3]);
        var ids=VerifiedIdentities.readTsvAllowEmpty(mapping);
        var level=TypedNbt.readCompressed(world.resolve("level.dat"));var levelData=TypedNbt.get(level,"Data");
        require(levelData!=null&&TypedNbt.get(levelData,"Player")==null,"Missing level data or embedded singleplayer profile");
        empty(world.resolve("playerdata"),true);empty(world.resolve("stats"),false);empty(world.resolve("advancements"),false);empty(world.resolve("utopia"),false);
        Path data=world.resolve("data"), market=data.resolve("utopia-market.json"),mirror=data.resolve("utopia-market.json.bak"),head=data.resolve("utopia-market.sha256"),safe=data.resolve("utopia-safes054.dat"),antenna=data.resolve("utopia-antennas.json");
        require(Files.isDirectory(data,LinkOption.NOFOLLOW_LINKS)&&data.toRealPath().equals(data),"Missing data directory: seed map with one stopped legacy boot, no logins");
        byte[] oldMarket=PlayerDataStore.read(market,2_000_000),oldSafe=PlayerDataStore.read(safe,TypedNbt.MAX_BYTES),oldAntenna=PlayerDataStore.read(antenna,4_000_000);
        require(Arrays.equals(oldMarket,PlayerDataStore.read(mirror,2_000_000))&&PlayerDataStore.hash(oldMarket).equals(new String(PlayerDataStore.read(head,64),StandardCharsets.US_ASCII)),"Market mirror/head mismatch");
        var marketRoot=StrictJson.object(StrictJson.parse(oldMarket));StrictJson.keys(marketRoot,"next","walletTokens");
        var ledger=StrictJson.object(marketRoot.get("next"));
        require(StrictJson.object(marketRoot.get("walletTokens")).isEmpty()&&ledger.get("pressure")==null&&ledger.get("port")==null&&StrictJson.object(ledger.get("used")).isEmpty(),"Prior market/player state: use migration, not fresh");
        var safeRoot=InventoryReceipt.compressed(oldSafe);var safeList=TypedNbt.get(safeRoot,"next");
        require(safeList!=null&&safeList.type()==9&&((TypedNbt.Sequence)safeList.value()).elements().isEmpty(),"Existing safes: use migration, not fresh");
        var antennaRoot=StrictJson.object(StrictJson.parse(oldAntenna));var next=StrictJson.object(antennaRoot.get("next"));
        require(StrictJson.object(next.get("live")).isEmpty()&&StrictJson.array(next.get("legacyReturns")).isEmpty(),"Existing antenna state: use migration, not fresh");
        byte[] m=NamedOwnership.marketFromLegacy(oldMarket,ids),s=NamedOwnership.safesFromLegacy(oldSafe,ids),a=NamedOwnership.antennasFromLegacy(oldAntenna,ids);
        NamedOwnership.validateWorld(List.of(),m,s,a);
        replace(market,m);replace(mirror,m);replace(head,PlayerDataStore.hash(m).getBytes(StandardCharsets.US_ASCII));replace(safe,s);replace(antenna,a);
        Path root=world.resolve("utopia");
        try(var store=new PlayerDataStore(world)){
            Path tickets=Files.createDirectory(root.resolve("enrollments"));
            for(String key:new TreeSet<>(ids.keys())){
                var b=ids.byName(new Nickname(key));var profile=new PlayerProfile(b.nickname(),0,cents,TypedNbt.compound(Map.of()),null,TypedNbt.compound(Map.of("utopiaPendingHillSpawn",new TypedNbt.Tag(1,1L))));
                writeNew(tickets.resolve(b.nickname().spelling()+".new"),(b.vanillaId()+"\n").getBytes(StandardCharsets.US_ASCII));
                var result=store.create(profile);require(result.directorySynced()||mode==TransactionCoordinator.Durability.PROCESS_CRASH_ONLY,"Profile directory sync failed");
            }
        }
        try(var c=new TransactionCoordinator(world,mode,true)){require(c.recover()==TransactionCoordinator.Outcome.NONE,"Unexpected WAL");NamedOwnership.validateWorld(c.allProfiles(),c.marketImage(),c.safeImage(),c.antennaImage());}
        byte[] map=PlayerDataStore.read(mapping,4*1024*1024);writeNew(root.resolve(ActivationManifest.MAPPING),map);
        writeNew(root.resolve(ActivationManifest.MARKER),StrictJson.encode(Map.of("schema",1,"authority","NAME_JSON","durability",mode.name(),"mappingSha256",PlayerDataStore.hash(map),"launcherOnly",true)));
        ActivationTool.main(new String[]{"verify",world.toString()});
        System.out.println("FRESH staging copy verified; no fabricated vanilla inventory");
    }
}
