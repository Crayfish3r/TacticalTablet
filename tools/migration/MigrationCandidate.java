package com.makar.utopia.persistence.player;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** Offline candidate exporter, never an activation or an in-place migration. */
public final class MigrationCandidate {
    private static final String MARKET="utopia-market.json", SAFE="utopia-safes054.dat", ANTENNA="utopia-antennas.json";
    private static final Set<String> WALLET=Set.of("UtopiaWalletCents","UtopiaContracts","UtopiaMarketTxn");
    private static final Set<String> OWNER_TAGS=Set.of("UtopiaSafeOwner","UtopiaRefugeeOwner","UtopiaPortFinder");
    private static void require(boolean valid,String message)throws IOException{if(!valid)throw new IOException(message);}
    private static byte[] read(Path p,int limit)throws IOException{return PlayerDataStore.read(p,limit);}
    private static byte[] gzip(TypedNbt.Tag root)throws IOException{
        var b=new ByteArrayOutputStream();try(var z=new GZIPOutputStream(b)){z.write(TypedNbt.write(root));}return b.toByteArray();
    }
    private static TypedNbt.Tag sanitized(TypedNbt.Tag root)throws IOException{
        var fields=new LinkedHashMap<>(TypedNbt.children(root));var forge=new LinkedHashMap<>(TypedNbt.children(fields.get("ForgeData")));
        var persisted=new LinkedHashMap<>(TypedNbt.children(forge.get("PlayerPersisted")));
        require(!persisted.containsKey(InventoryReceipt.KEY),"Unexpected new receipt in legacy playerdata");
        WALLET.forEach(persisted::remove);PlayerProfile.BOUNDARY_KEYS.forEach(forge::remove);
        forge.put("PlayerPersisted",TypedNbt.compound(persisted));fields.put("ForgeData",TypedNbt.compound(forge));return TypedNbt.compound(fields);
    }
    // Deliberately detect, not rewrite arbitrary item/entity NBT. The backup remains authoritative.
    private static long legacyMarkers(TypedNbt.Tag t)throws IOException{
        long n=0;if(t.type()==10){for(var e:TypedNbt.children(t).entrySet()){if(OWNER_TAGS.contains(e.getKey()))n++;n+=legacyMarkers(e.getValue());}}
        else if(t.type()==9)for(var e:((TypedNbt.Sequence)t.value()).elements())n+=legacyMarkers(e);return n;
    }
    static byte[] stableMarket(byte[] raw,Map<UUID,PlayerProfile> legacy)throws IOException{
        var m=StrictJson.object(StrictJson.parse(raw));boolean prepared=m.containsKey("previous")||m.containsKey("player")||m.containsKey("token");
        if(!prepared){StrictJson.keys(m,"next","walletTokens");return raw;}
        StrictJson.keys(m,"previous","next","player","token","walletTokens");
        UUID actor=PlayerProfile.canonicalUuid(StrictJson.string(m.get("player"))), token=PlayerProfile.canonicalUuid(StrictJson.string(m.get("token")));
        require(!token.equals(new UUID(0,0))&&legacy.containsKey(actor),"Missing actor/invalid prepared market token");
        var tokens=StrictJson.object(m.get("walletTokens"));require(tokens.containsKey(actor.toString()),"Missing prior market token");
        String priorText=StrictJson.string(tokens.get(actor.toString()));UUID prior=priorText.isEmpty()?null:PlayerProfile.canonicalUuid(priorText);
        require(!token.equals(prior),"Prepared market token equals prior");
        UUID actual=legacy.get(actor).marketReceipt();Object next;
        if(token.equals(actual)){next=m.get("next");tokens.put(actor.toString(),token.toString());}
        else {require(Objects.equals(prior,actual),"Unrelated market receipt");next=m.get("previous");if(prior==null)tokens.remove(actor.toString());}
        return StrictJson.encode(Map.of("next",StrictJson.object(next),"walletTokens",tokens));
    }
    record Plan(Map<UUID,PlayerProfile> profiles,byte[] market,byte[] safes,byte[] antennas,long markers,int vanillaFiles){}
    static Plan plan(Path source,Path mapping)throws IOException{
        source=source.toRealPath();
        Path newRoot=source.resolve("utopia");
        if(Files.exists(newRoot,LinkOption.NOFOLLOW_LINKS)){
            require(Files.isDirectory(newRoot,LinkOption.NOFOLLOW_LINKS),"Unsafe existing utopia directory");
            try(var entries=Files.newDirectoryStream(newRoot)){require(!entries.iterator().hasNext(),"Existing utopia state: candidate export refuses any merge");}
        }
        var ids=VerifiedIdentities.readTsv(mapping);var audit=MigrationDryRun.inspect(source,mapping);
        require(audit.ok(),"Legacy dry-run blocked: "+String.join("; ",audit.issues()));
        var level=TypedNbt.readCompressed(source.resolve("level.dat"));var data=TypedNbt.get(level,"Data");require(data!=null&&data.type()==10,"Invalid level.dat");
        require(TypedNbt.get(data,"Player")==null,"Embedded singleplayer Player unsupported");
        var legacy=new TreeMap<UUID,PlayerProfile>();var named=new TreeMap<UUID,PlayerProfile>();long markers=0;int files=0;
        try(var stream=Files.newDirectoryStream(source.resolve("playerdata"),"*.dat")){
            for(var p:stream){UUID id=PlayerProfile.canonicalUuid(p.getFileName().toString().replaceFirst("\\.dat$",""));var binding=ids.byId(id);var root=InventoryReceipt.compressed(read(p,TypedNbt.MAX_BYTES));
                require(InventoryReceipt.read(read(p,TypedNbt.MAX_BYTES),id)==null,"Unexpected new inventory receipt");
                var profile=PlayerProfile.fromLegacy(binding.nickname(),id,root);files++;markers+=legacyMarkers(root);
                if(profile.isPresent()){legacy.put(id,profile.get());named.put(id,NamedOwnership.profileFromLegacy(profile.get(),ids));}
            }
        }
        require(!named.isEmpty(),"No initialized profiles; no implicit account creation");
        Path d=source.resolve("data");byte[] old=read(d.resolve(MARKET),2_000_000);
        require(Arrays.equals(old,read(d.resolve(MARKET+".bak"),2_000_000))&&PlayerDataStore.hash(old).equals(new String(read(d.resolve("utopia-market.sha256"),64),StandardCharsets.US_ASCII)),"Market mirror/digest mismatch");
        byte[] rawSafe=read(d.resolve(SAFE),TypedNbt.MAX_BYTES),rawAntenna=read(d.resolve(ANTENNA),4_000_000);
        markers+=legacyMarkers(InventoryReceipt.compressed(rawSafe));
        byte[] market=NamedOwnership.marketFromLegacy(stableMarket(old,legacy),ids),safes=NamedOwnership.safesFromLegacy(rawSafe,ids),antennas=NamedOwnership.antennasFromLegacy(rawAntenna,ids);
        NamedOwnership.validateWorld(named.values(),market,safes,antennas);
        require(market.length<=2_000_000&&safes.length<=TypedNbt.MAX_BYTES&&antennas.length<=4_000_000,"Candidate store exceeds limit");
        return new Plan(Map.copyOf(named),market,safes,antennas,markers,files);
    }
    private static void write(Path path,byte[] data)throws IOException{
        try(var ch=java.nio.channels.FileChannel.open(path,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)){var b=java.nio.ByteBuffer.wrap(data);while(b.hasRemaining())ch.write(b);ch.force(true);}
    }
    static void export(Path source,Path mapping,Path target,TransactionCoordinator.Durability mode)throws IOException{
        source=source.toRealPath();target=target.toAbsolutePath().normalize();require(!target.startsWith(source)&&!Files.exists(target,LinkOption.NOFOLLOW_LINKS),"Candidate must be a new directory outside source");
        var p=plan(source,mapping);Files.createDirectory(target);var d=Files.createDirectory(target.resolve("data"));var v=Files.createDirectory(target.resolve("playerdata"));
        write(d.resolve(MARKET),p.market);write(d.resolve(MARKET+".bak"),p.market);write(d.resolve("utopia-market.sha256"),PlayerDataStore.hash(p.market).getBytes(StandardCharsets.US_ASCII));write(d.resolve(SAFE),p.safes);write(d.resolve(ANTENNA),p.antennas);
        try(var files=Files.newDirectoryStream(source.resolve("playerdata"),"*.dat")){for(var f:files){UUID id=PlayerProfile.canonicalUuid(f.getFileName().toString().replaceFirst("\\.dat$",""));byte[] raw=read(f,TypedNbt.MAX_BYTES);byte[] next=raw;
            if(p.profiles.containsKey(id)){var before=InventoryReceipt.compressed(raw);var after=sanitized(before);next=gzip(after);require(after.equals(InventoryReceipt.compressed(next)),"Vanilla NBT roundtrip mismatch");
                // All fields outside the three wallet keys and three boundary keys are untouched.
                for(var entry:TypedNbt.children(before).entrySet())if(!entry.getKey().equals("ForgeData"))require(entry.getValue().equals(TypedNbt.get(after,entry.getKey())),"Vanilla field changed: "+entry.getKey());
            }write(v.resolve(f.getFileName()),next);
        }}
        try(var store=new PlayerDataStore(target)){for(var profile:p.profiles.values()){var result=store.create(profile);require(result.directorySynced()||mode==TransactionCoordinator.Durability.PROCESS_CRASH_ONLY,"Profile directory sync failed");}}
        try(var c=new TransactionCoordinator(target,mode,true)){require(c.recover()==TransactionCoordinator.Outcome.NONE,"Unexpected WAL");var profiles=c.allProfiles();require(new HashSet<>(profiles).equals(new HashSet<>(p.profiles.values())),"Profile readback mismatch");NamedOwnership.validateWorld(profiles,c.marketImage(),c.safeImage(),c.antennaImage());}
        write(target.resolve("DO_NOT_START.txt"),("OFFLINE CANDIDATE ONLY. No level.dat. Runtime activation prohibited.\nProfiles: "+p.profiles.size()+"\nVanilla files: "+p.vanillaFiles+"\nKnown legacy owner tags detected in scanned NBT: "+p.markers+"\nChunk/entity/container and market payload scan not completed.\nDurability: "+mode+"\n").getBytes(StandardCharsets.UTF_8));
    }
    public static void main(String[] args)throws Exception{
        if(args.length==3&&args[0].equals("inspect")){var p=plan(Path.of(args[1]),Path.of(args[2]));System.out.println("CANDIDATE ONLY: profiles="+p.profiles.size()+", vanilla="+p.vanillaFiles+", known owner markers="+p.markers);return;}
        if(args.length==5&&args[0].equals("export")){export(Path.of(args[1]),Path.of(args[2]),Path.of(args[3]),TransactionCoordinator.Durability.valueOf(args[4]));System.out.println("CANDIDATE EXPORTED; ACTIVATION BLOCKED");return;}
        throw new IllegalArgumentException("Use inspect WORLD MAPPING or export WORLD MAPPING NEW_DIR DURABILITY (stopped snapshot only)");
    }
}
