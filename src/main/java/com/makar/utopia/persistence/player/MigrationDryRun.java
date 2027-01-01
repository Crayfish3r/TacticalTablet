package com.makar.utopia.persistence.player;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Read-only offline candidate audit. Never writes profiles or resolves prepared transactions. */
public final class MigrationDryRun {
    private MigrationDryRun(){}
    record Mapping(Nickname nickname,String source){}
    record Report(int candidates,List<String> issues){boolean ok(){return issues.isEmpty();}}
    public static void main(String[] args){
        if(args.length!=3||!args[0].equals("--server-stopped")){System.err.println("Usage: MigrationDryRun --server-stopped WORLD mapping.tsv");System.exit(2);}
        try{Report r=inspect(Path.of(args[1]),Path.of(args[2]));System.out.println("Candidates: "+r.candidates);for(String s:r.issues)System.out.println("BLOCK: "+s);System.out.println(r.ok()?"CANDIDATE CHECK OK (NOT activation approval)":"CANDIDATE CHECK BLOCKED");if(!r.ok())System.exit(1);}
        catch(IOException|RuntimeException e){System.err.println("BLOCK: "+e.getMessage());System.exit(1);}
    }
    static Map<UUID,Mapping> mappings(Path file)throws IOException{
        var out=new LinkedHashMap<UUID,Mapping>();var names=new HashSet<String>();
        String text=StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(PlayerDataStore.read(file,1024*1024))).toString();
        int line=0;for(String s:text.split("\\R",-1)){line++;if(s.isBlank()||s.startsWith("#"))continue;String[] f=s.split("\t",-1);if(f.length!=3||f[2].isBlank()||f[2].length()>200)throw new IOException("Invalid manifest line "+line);
            UUID id=PlayerProfile.canonicalUuid(f[0]);Nickname nick;try{nick=new Nickname(f[1]);}catch(IllegalArgumentException ex){throw new IOException("Invalid nickname on line "+line,ex);}
            if(out.putIfAbsent(id,new Mapping(nick,f[2]))!=null||!names.add(nick.key()))throw new IOException("Duplicate UUID or nickname on line "+line);
        }return out;
    }
    static Report inspect(Path world,Path manifest)throws IOException{
        Path root=world.toRealPath(), dir=root.resolve("playerdata"), data=root.resolve("data");
        if(!Files.isDirectory(dir,LinkOption.NOFOLLOW_LINKS)||!dir.toRealPath().equals(dir))throw new IOException("Missing or unsafe playerdata directory");
        if(!Files.isDirectory(data,LinkOption.NOFOLLOW_LINKS)||!data.toRealPath().equals(data))throw new IOException("Missing or unsafe data directory");
        var mappings=mappings(manifest);var issues=new ArrayList<String>();var profiles=new HashMap<UUID,PlayerProfile>();var seen=new HashSet<UUID>();
        try(var files=Files.newDirectoryStream(dir)){
            for(Path file:files){String n=file.getFileName().toString();if(n.endsWith(".dat_old")){if(!Files.isRegularFile(dir.resolve(n.substring(0,n.length()-4)),LinkOption.NOFOLLOW_LINKS))issues.add("Orphan legacy backup "+n);continue;}if(!n.endsWith(".dat"))continue;
                try{UUID id=PlayerProfile.canonicalUuid(n.substring(0,n.length()-4));if(!seen.add(id))throw new IOException("Duplicate player file");var raw=TypedNbt.readCompressed(file);var mapping=mappings.get(id);
                    // A placeholder name is used only to detect an initialized unmapped wallet, never persisted.
                    var profile=PlayerProfile.fromLegacy(mapping==null?new Nickname("Unmapped"):mapping.nickname,id,raw);
                    if(profile.isPresent()){profiles.put(id,profile.get());if(mapping==null)issues.add("No verified nickname for "+id);else{var p=profile.get();if(!p.equals(PlayerProfile.decode(p.encode())))throw new IOException("Profile round trip mismatch");}}
                }catch(IOException|RuntimeException ex){issues.add(n+": "+ex.getMessage());}
            }
        }
        for(UUID id:mappings.keySet())if(!seen.contains(id))issues.add("Manifest UUID without current playerdata: "+id);
        try{market(data,profiles,issues);}catch(IOException|RuntimeException ex){issues.add("Market: "+ex.getMessage());}
        try{antennas(data,mappings,profiles,issues);}catch(IOException|RuntimeException ex){issues.add("Antennas: "+ex.getMessage());}
        try{safes(data,mappings,profiles,issues);}catch(IOException|RuntimeException ex){issues.add("Safes: "+ex.getMessage());}
        for(var e:profiles.entrySet())try{
            for(String field:List.of("contacts","peopleBlocks")){
                var links=TypedNbt.get(e.getValue().journal(),field);
                if(links!=null)for(String id:TypedNbt.children(links).keySet())
                    owner(PlayerProfile.canonicalUuid(id),field.equals("contacts")?"contact":"blocked player",mappings,profiles,issues);
            }
        }catch(IOException ex){issues.add("Contacts "+e.getKey()+": "+ex.getMessage());}
        Path utopia=root.resolve("utopia");if(Files.exists(utopia,LinkOption.NOFOLLOW_LINKS)){
            if(!Files.isDirectory(utopia,LinkOption.NOFOLLOW_LINKS)||!utopia.toRealPath().equals(utopia))issues.add("Unsafe target directory");else for(String child:List.of("players","backups","transactions","migration")){
                Path p=utopia.resolve(child);if(Files.exists(p,LinkOption.NOFOLLOW_LINKS)){if(!Files.isDirectory(p,LinkOption.NOFOLLOW_LINKS))issues.add("Unsafe target "+p);else try(var files=Files.newDirectoryStream(p)){if(files.iterator().hasNext())issues.add("Existing target state: "+child+" (no merge or overwrite)");}}
            }
        }
        return new Report(profiles.size(),List.copyOf(issues));
    }
    private static void market(Path data,Map<UUID,PlayerProfile> profiles,List<String> issues)throws IOException{
        Path f=data.resolve("utopia-market.json"),b=data.resolve("utopia-market.json.bak"),h=data.resolve("utopia-market.sha256");
        if(!Files.exists(f,LinkOption.NOFOLLOW_LINKS)&&!Files.exists(b,LinkOption.NOFOLLOW_LINKS)&&!Files.exists(h,LinkOption.NOFOLLOW_LINKS)){
            if(profiles.values().stream().anyMatch(p->p.marketReceipt()!=null))throw new IOException("Missing market with wallet receipts");return;
        }
        byte[] bytes=PlayerDataStore.read(f,2_000_000),backup=PlayerDataStore.read(b,2_000_000);String head=new String(PlayerDataStore.read(h,64),StandardCharsets.US_ASCII);
        if(!PlayerDataStore.hash(bytes).equals(head)||!Arrays.equals(bytes,backup))throw new IOException("Market digest/mirror mismatch; recover using original version");
        var m=StrictJson.object(StrictJson.parse(bytes));
        var next=StrictJson.object(m.get("next"));var tokens=StrictJson.object(m.get("walletTokens"));var observed=new HashMap<UUID,UUID>();
        boolean prepared=m.get("player")!=null||m.get("token")!=null||m.get("previous")!=null;
        UUID actor=prepared?PlayerProfile.canonicalUuid(StrictJson.string(m.get("player"))):null;
        for(var e:tokens.entrySet()){UUID id=PlayerProfile.canonicalUuid(e.getKey());String value=StrictJson.string(e.getValue());
            if(value.isEmpty()){if(!id.equals(actor))throw new IOException("Unexpected null market marker for "+id);observed.put(id,null);}
            else observed.put(id,PlayerProfile.canonicalUuid(value));}
        var actual=new HashMap<UUID,UUID>();profiles.forEach((id,p)->{if(p.marketReceipt()!=null)actual.put(id,p.marketReceipt());});
        if(prepared){
            var previous=StrictJson.object(m.get("previous"));UUID token=PlayerProfile.canonicalUuid(StrictJson.string(m.get("token")));
            if(!observed.containsKey(actor)||!profiles.containsKey(actor))throw new IOException("Prepared market missing prior marker or actor wallet");
            UUID saved=actual.get(actor),prior=observed.get(actor);
            // Exactly the current MarketStore selection rule; no recovery write is performed here.
            if(token.equals(saved))observed.put(actor,token);
            else if(Objects.equals(prior,saved)){next=previous;if(prior==null)observed.remove(actor);}
            else throw new IOException("Unrelated prepared market receipt: "+actor);
        }
        for(var e:observed.entrySet())if(!Objects.equals(actual.get(e.getKey()),e.getValue()))issues.add("Market receipt mismatch/missing playerdata: "+e.getKey());
        for(var e:actual.entrySet())if(!Objects.equals(observed.get(e.getKey()),e.getValue()))issues.add("Wallet receipt absent/mismatched in market: "+e.getKey());
        var pressure=next.get("pressure");if(pressure!=null){UUID id=PlayerProfile.canonicalUuid(StrictJson.string(StrictJson.object(pressure).get("owner")));if(!profiles.containsKey(id))issues.add("Pressure owner without wallet: "+id);}
    }
    private static void owner(UUID id,String where,Map<UUID,Mapping> mappings,Map<UUID,PlayerProfile> profiles,List<String> issues){if(!mappings.containsKey(id)||!profiles.containsKey(id))issues.add("Unresolved "+where+" owner/reference: "+id);}
    private static void antennas(Path data,Map<UUID,Mapping> mappings,Map<UUID,PlayerProfile> profiles,List<String> issues)throws IOException{
        Path f=data.resolve("utopia-antennas.json");if(!Files.exists(f,LinkOption.NOFOLLOW_LINKS)){for(var p:profiles.values())if(TypedNbt.get(p.journal(),"antennaTxn")!=null)issues.add("Missing antenna store with receipts");return;}
        var m=StrictJson.object(StrictJson.parse(PlayerDataStore.read(f,4_000_000)));if(StrictJson.integer(m.get("version"))!=1)throw new IOException("Unsupported antenna version");
        if(m.get("previous")!=null||m.get("player")!=null||m.get("token")!=null||m.get("prior")!=null)throw new IOException("Prepared antenna transaction; original recovery required");
        var live=StrictJson.object(StrictJson.object(m.get("next")).get("live"));for(var v:live.values())owner(PlayerProfile.canonicalUuid(StrictJson.string(StrictJson.object(v).get("owner"))),"antenna",mappings,profiles,issues);
    }
    private static void safes(Path data,Map<UUID,Mapping> mappings,Map<UUID,PlayerProfile> profiles,List<String> issues)throws IOException{
        Path f=data.resolve("utopia-safes054.dat");if(!Files.exists(f,LinkOption.NOFOLLOW_LINKS)){for(var p:profiles.values())if(TypedNbt.get(p.journal(),"safeTxn054")!=null)issues.add("Missing safe store with receipts");return;}
        var t=TypedNbt.readCompressed(f);long version=TypedNbt.number(TypedNbt.get(t,"version"),3);
        if(version!=2&&version!=4)throw new IOException("Safe version requires original migration");
        for(String k:List.of("token","actor","previous","prior"))if(TypedNbt.get(t,k)!=null)throw new IOException("Prepared safe transaction; original recovery required");
        var next=TypedNbt.get(t,"next");if(next==null||next.type()!=9)throw new IOException("Invalid safe list");
        UUID synthetic=UUID.nameUUIDFromBytes("utopia:admin_safe_test".getBytes(StandardCharsets.UTF_8));
        for(var e:((TypedNbt.Sequence)next.value()).elements()){UUID id=TypedNbt.uuid(TypedNbt.get(e,"owner"));if(!id.equals(synthetic))owner(id,"safe",mappings,profiles,issues);}
    }
}
