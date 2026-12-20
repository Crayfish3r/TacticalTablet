package com.makar.utopia.persistence.player;

import java.io.IOException;
import java.util.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;

/** An immutable, explicitly verified launcher export, not an authentication implementation.
 * UUIDs are technical legacy locators only. No fallback to an offline UUID or client text. */
public final class VerifiedIdentities {
    public record Binding(UUID vanillaId, Nickname nickname, String evidence) {
        public Binding {
            Objects.requireNonNull(vanillaId); Objects.requireNonNull(nickname);
            if(vanillaId.equals(new UUID(0,0)) || evidence==null || evidence.isBlank() || evidence.length()>256
                    || evidence.chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("Invalid identity evidence");
        }
    }
    private final Map<UUID,Binding> ids;
    private final Map<String,Binding> names;
    public VerifiedIdentities(Collection<Binding> bindings) throws IOException {
        var a=new HashMap<UUID,Binding>(); var b=new HashMap<String,Binding>();
        for(var binding:bindings) {
            if(binding.vanillaId().equals(NamedOwnership.TEST_UUID) || a.putIfAbsent(binding.vanillaId(),binding)!=null
                    || b.putIfAbsent(binding.nickname().key(),binding)!=null) throw new IOException("Duplicate/reserved identity binding");
        }
        ids=Map.copyOf(a); names=Map.copyOf(b);
    }
    public Binding byId(UUID id) throws IOException { var b=ids.get(id); if(b==null)throw new IOException("Unresolved legacy UUID: "+id);return b; }
    public Binding byName(Nickname name) throws IOException { var b=names.get(name.key()); if(b==null)throw new IOException("Unknown nickname: "+name.spelling());return b; }
    public Binding verifySession(UUID id, String serverProfileName) throws IOException {
        var b=byId(id);
        if(!b.nickname().spelling().equals(serverProfileName))throw new IOException("Server profile differs from verified canonical spelling");
        return b;
    }
    /** TSV columns: exact legacy UUID, canonical nickname, verified source label (not a secret). */
    public static VerifiedIdentities readTsv(Path path)throws IOException{return readTsv(path,false);}
    public static VerifiedIdentities readTsvAllowEmpty(Path path)throws IOException{return readTsv(path,true);}
    private static VerifiedIdentities readTsv(Path path,boolean allowEmpty)throws IOException{
        byte[] bytes=PlayerDataStore.read(path,4*1024*1024);String text=StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
        var list=new ArrayList<Binding>();int number=0;
        for(String line:text.split("\\R")){
            number++;if(line.isBlank()||line.startsWith("#"))continue;String[] fields=line.split("\\t",-1);
            if(fields.length!=3)throw new IOException("Invalid identity TSV line "+number);
            try{list.add(new Binding(PlayerProfile.canonicalUuid(fields[0]),new Nickname(fields[1]),fields[2]));}catch(IllegalArgumentException ex){throw new IOException("Invalid identity TSV line "+number,ex);}
        }
        if(list.isEmpty()&&!allowEmpty)throw new IOException("Empty identity mapping");return new VerifiedIdentities(list);
    }
    public Set<String> keys(){return names.keySet();}
}
