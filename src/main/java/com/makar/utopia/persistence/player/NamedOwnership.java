package com.makar.utopia.persistence.player;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** Detached, explicit versioned conversion of stable stores. Never recursively replaces UUIDs. */
public final class NamedOwnership {
    static final UUID TEST_UUID=UUID.nameUUIDFromBytes("utopia:admin_safe_test".getBytes(StandardCharsets.UTF_8));
    public static final String TEST_OWNER="@admin-safe-test";
    private NamedOwnership(){}
    static void require(boolean valid,String message)throws IOException{if(!valid)throw new IOException(message);}
    public static String key(String value)throws IOException{
        try{var n=new Nickname(value);require(n.key().equals(value),"Noncanonical owner key: "+value);return value;}
        catch(IllegalArgumentException ex){throw new IOException("Invalid owner key",ex);}
    }
    private static String resolve(VerifiedIdentities ids,UUID id,boolean test)throws IOException{
        return test&&TEST_UUID.equals(id)?TEST_OWNER:ids.byId(id).nickname().key();
    }
    private static String owner(String value,boolean test)throws IOException{return test&&TEST_OWNER.equals(value)?value:key(value);}
    private static Map<String,Object> json(byte[] image)throws IOException{return StrictJson.object(StrictJson.parse(image));}
    private static TypedNbt.Tag string(String value){return new TypedNbt.Tag(8,value);}
    private static TypedNbt.Tag integer(int value){return new TypedNbt.Tag(3,value);}
    private static String text(TypedNbt.Tag tag)throws IOException{require(tag!=null&&tag.type()==8,"Expected owner string");return StrictJson.string(tag.value());}
    private static byte[] gzip(TypedNbt.Tag tag)throws IOException{
        var out=new ByteArrayOutputStream();try(var gzip=new GZIPOutputStream(out)){gzip.write(TypedNbt.write(tag));}byte[] bytes=out.toByteArray();require(bytes.length<=TypedNbt.MAX_BYTES,"Compressed NBT size limit");return bytes;
    }
    @FunctionalInterface private interface Convert {String apply(String value)throws IOException;}
    private static Map<String,Object> changeKeys(Map<String,Object> original,Convert convert)throws IOException{
        var result=new TreeMap<String,Object>();for(var e:original.entrySet()){String k=convert.apply(e.getKey());require(!result.containsKey(k),"Owner key collision: "+k);result.put(k,e.getValue());}return result;
    }
    private static void pressure(Map<String,Object> next,Convert convert)throws IOException{
        if(next.get("pressure")==null)return;var pressure=StrictJson.object(next.get("pressure"));
        PlayerProfile.canonicalUuid(StrictJson.string(pressure.get("id")));
        pressure.put("owner",convert.apply(StrictJson.string(pressure.get("owner"))));
    }
    public static byte[] marketFromLegacy(byte[] image,VerifiedIdentities ids)throws IOException{
        var root=json(image);StrictJson.keys(root,"next","walletTokens");
        Convert convert=s->resolve(ids,PlayerProfile.canonicalUuid(s),false);
        root.put("walletTokens",changeKeys(StrictJson.object(root.get("walletTokens")),convert));pressure(StrictJson.object(root.get("next")),convert);
        root.put("ownerSchema",1);byte[] next=StrictJson.encode(root);marketTokens(next);return next;
    }
    static boolean namedMarket(byte[] image)throws IOException{return json(image).containsKey("ownerSchema");}
    static Map<String,Object> marketTokens(byte[] image)throws IOException{
        require(image.length<=2_000_000,"Market image size");var root=json(image);StrictJson.keys(root,"ownerSchema","next","walletTokens");require(StrictJson.integer(root.get("ownerSchema"))==1,"Unknown market owner schema");
        pressure(StrictJson.object(root.get("next")),NamedOwnership::key);var tokens=StrictJson.object(root.get("walletTokens"));
        for(var e:tokens.entrySet()){key(e.getKey());String value=StrictJson.string(e.getValue());if(!value.isEmpty())PlayerProfile.canonicalUuid(value);}return tokens;
    }
    /** Cash telemetry is delegated to the existing InfoStats.cash implementation, not reimplemented. */
    @FunctionalInterface public interface CashObserver{void cash(Map<String,Long> orders,long before,long after,long now);}
    public static byte[] balanceMarket(byte[] image,PlayerProfile old,long cents,UUID txn,long now,CashObserver observer)throws IOException{
        var tokens=marketTokens(image);String previous=(String)tokens.get(old.username().key());
        require(Objects.equals(previous==null||previous.isEmpty()?null:PlayerProfile.canonicalUuid(previous),old.marketReceipt()),"Market receipt differs");
        require(cents>=0&&old.balanceCents()!=cents&&now>0&&txn!=null&&!txn.equals(new UUID(0,0)),"Invalid balance change");
        var root=json(image);var ledger=StrictJson.object(root.get("next"));var raw=StrictJson.object(ledger.get("orders"));var orders=new TreeMap<String,Long>();
        for(var e:raw.entrySet())orders.put(e.getKey(),StrictJson.integer(e.getValue()));
        observer.cash(orders,old.balanceCents(),cents,now);ledger.put("orders",orders);
        StrictJson.object(root.get("walletTokens")).put(old.username().key(),txn.toString());byte[] result=StrictJson.encode(root);marketTokens(result);return result;
    }
    public static final int SAFE_LIMIT=10_000;
    public static UUID legacySafeId(UUID token){
        return UUID.nameUUIDFromBytes(("utopia:safe:"+token).getBytes(StandardCharsets.UTF_8));
    }
    // Preserve installed marker IDs. Packed v3 IDs are bearer secrets, never public IDs.
    static byte[] upgradeSafes(byte[] image)throws IOException{
        var root=convertSafeRoot(InventoryReceipt.compressed(image),false,s->s,null);
        if(safeVersion(image)==4)return image;
        var rows=new ArrayList<TypedNbt.Tag>();
        for(var tag:((TypedNbt.Sequence)TypedNbt.get(root,"next").value()).elements()){
            var f=new LinkedHashMap<>(TypedNbt.children(tag));
            var slot=f.remove("slot");
            if(!f.containsKey("dimension")){
                var token=f.get("id");
                f.put("legacySlot",slot);
                f.put("token",token);
                f.put("id",PlayerWalletBackend.uuidTag(legacySafeId(TypedNbt.uuid(token))));
            }
            rows.add(TypedNbt.compound(f));
        }
        var result=gzip(TypedNbt.compound(Map.of("version",integer(4),"next",new TypedNbt.Tag(9,new TypedNbt.Sequence(10,rows)))));
        validateSafes(result);
        return result;
    }
    private static void validateSafe(Map<String,TypedNbt.Tag> f,String name,UUID id,Set<UUID> objects,Set<String> sites)throws IOException{
        long revision=TypedNbt.number(f.get("revision"),4);
        long open=TypedNbt.number(f.get("breached"),1);
        require(!f.containsKey("slot")&&revision>=0&&revision<Long.MAX_VALUE&&(open==0||open==1),"Invalid safe state");
        require(f.get("items")!=null&&f.get("items").type()==9,"Missing safe contents");
        var items=(TypedNbt.Sequence)f.get("items").value();
        require(items.elementType()==10&&items.elements().size()==54,"Invalid safe inventory");
        if(f.containsKey("dimension")){
            String dimension=text(f.get("dimension"));
            require(!f.containsKey("token")&&!f.containsKey("legacySlot")&&dimension.matches("([a-z0-9_.-]+:)?[a-z0-9_./-]+")
                    &&Set.of("east","west","north","south").contains(text(f.get("facing")))
                    &&sites.add(dimension+"/"+TypedNbt.number(f.get("pos"),4)),"Invalid/duplicate installed safe");
        }else{
            UUID token=TypedNbt.uuid(f.get("token"));
            require(!name.equals(TEST_OWNER)&&open==0&&!f.containsKey("pos")&&!f.containsKey("facing")&&objects.add(token),"Invalid packed safe");
            if(f.containsKey("legacySlot")){
                long slot=TypedNbt.number(f.get("legacySlot"),3);
                require((slot==1||slot==2)&&id.equals(legacySafeId(token)),"Invalid legacy safe token");
            }
            for(var item:items.elements()){
                var count=TypedNbt.children(item).get("Count");
                require(count==null||TypedNbt.number(count,1)==0,"Packed safe contains items");
            }
        }
    }
    private static TypedNbt.Tag convertSafeRoot(TypedNbt.Tag root,boolean legacy,Convert convert,VerifiedIdentities ids)throws IOException{
        var fields=TypedNbt.children(root);
        long version=TypedNbt.number(fields.get("version"),3);
        require(fields.keySet().equals(Set.of("version","next"))&&(version==4||version==(legacy?2:3)),"Unresolved/unsupported safe checkpoint");
        var list=fields.get("next");require(list.type()==9,"Invalid safe list");var seq=(TypedNbt.Sequence)list.value();require(seq.elements().isEmpty()||seq.elementType()==10,"Invalid safe list type");
        require(seq.elements().size()<=SAFE_LIMIT,"Too many safes");
        var sites=new HashSet<String>();
        var keys=new HashSet<String>();var objects=new HashSet<UUID>();var result=new ArrayList<TypedNbt.Tag>();
        for(var tag:seq.elements()){
            var f=new LinkedHashMap<>(TypedNbt.children(tag));String name=legacy?resolve(ids,TypedNbt.uuid(f.get("owner")),true):owner(text(f.get("owner")),true);name=owner(convert.apply(name),true);
            var id=TypedNbt.uuid(f.get("id"));
            require(objects.add(id),"Duplicate safe ID or token");
            if(version==4){
                require(!name.equals(TEST_OWNER)||keys.add(name),"Duplicate test safe");
                validateSafe(f,name,id,objects,sites);
            }else{
                long slot=TypedNbt.number(f.get("slot"),3);
                require((slot==1||slot==2)&&(!name.equals(TEST_OWNER)||slot==1)&&keys.add(name+"/"+slot),"Invalid legacy safe identity");
            }
            f.put("owner",string(name));result.add(TypedNbt.compound(f));
        }
        return TypedNbt.compound(Map.of("version",integer(version==4?4:3),"next",new TypedNbt.Tag(9,new TypedNbt.Sequence(seq.elementType(),List.copyOf(result)))));
    }
    public static byte[] safesFromLegacy(byte[] image,VerifiedIdentities ids)throws IOException{return gzip(convertSafeRoot(InventoryReceipt.compressed(image),true,s->s,ids));}
    static int safeVersion(byte[] image)throws IOException{return Math.toIntExact(TypedNbt.number(TypedNbt.get(InventoryReceipt.compressed(image),"version"),3));}
    static void validateSafes(byte[] image)throws IOException{convertSafeRoot(InventoryReceipt.compressed(image),false,s->s,null);}
    private static void antennaOwners(Map<String,Object> root,int version,Convert convert)throws IOException{
        StrictJson.keys(root,"version","next");require(StrictJson.integer(root.get("version"))==version,"Unresolved/unsupported antenna checkpoint");
        var next=StrictJson.object(root.get("next"));StrictJson.keys(next,"live","legacyReturns");StrictJson.array(next.get("legacyReturns"));
        for(var e:StrictJson.object(next.get("live")).entrySet()){
            var a=StrictJson.object(e.getValue());require(PlayerProfile.canonicalUuid(e.getKey()).equals(PlayerProfile.canonicalUuid(StrictJson.string(a.get("id")))),"Antenna ID mismatch");
            PlayerProfile.canonicalUuid(StrictJson.string(a.get("attempt")));a.put("owner",convert.apply(StrictJson.string(a.get("owner"))));
        }
    }
    public static byte[] antennasFromLegacy(byte[] image,VerifiedIdentities ids)throws IOException{
        var root=json(image);antennaOwners(root,1,s->resolve(ids,PlayerProfile.canonicalUuid(s),false));root.put("version",2);byte[] result=StrictJson.encode(root);validateAntennas(result);return result;
    }
    static int antennaVersion(byte[] image)throws IOException{return Math.toIntExact(StrictJson.integer(json(image).get("version")));}
    static void validateAntennas(byte[] image)throws IOException{require(image.length<=4_000_000,"Antenna image size");antennaOwners(json(image),2,NamedOwnership::key);}
    private static PlayerProfile contacts(PlayerProfile profile,Convert convert,Nickname target,long revision)throws IOException{
        var j=new LinkedHashMap<>(TypedNbt.children(profile.journal()));var old=j.get("contacts");
        if(old!=null){var result=new TreeMap<String,TypedNbt.Tag>();for(var e:TypedNbt.children(old).entrySet()){
            long flag=TypedNbt.number(e.getValue(),1);require(flag==0||flag==1,"Invalid contact flag");String k=key(convert.apply(e.getKey()));require(!k.equals(target.key())&&result.putIfAbsent(k,e.getValue())==null,"Contact self-link/collision");
        }j.put("contacts",TypedNbt.compound(result));}
        var blocks=j.get("peopleBlocks");
        if(blocks!=null){
            var entries=TypedNbt.children(blocks);
            require(entries.size()<=128,"Too many blocked players");
            var converted=new TreeMap<String,TypedNbt.Tag>();
            for(var entry:entries.entrySet()){
                String name=text(entry.getValue());
                require(!name.isBlank() && name.length()<=32,"Invalid blocked player label");
                String k=key(convert.apply(entry.getKey()));
                require(!k.equals(target.key()) && converted.putIfAbsent(k,entry.getValue())==null,"Block self-link/collision");
            }
            j.put("peopleBlocks",TypedNbt.compound(converted));
        }
        var candidate=new PlayerProfile(target,revision,profile.balanceCents(),TypedNbt.compound(j),profile.marketReceipt(),profile.boundary());return PlayerProfile.decode(candidate.encode());
    }
    public static PlayerProfile profileFromLegacy(PlayerProfile p,VerifiedIdentities ids)throws IOException{
        require(ids.byName(p.username()).nickname().equals(p.username()),"Profile canonical spelling differs");return contacts(p,s->resolve(ids,PlayerProfile.canonicalUuid(s),false),p.username(),p.revision());
    }
    public static void validateProfile(PlayerProfile p)throws IOException{contacts(p,NamedOwnership::key,p.username(),p.revision());}
    /** Cross-reference validation for all known named checkpoint participants. Missing offline
     * owners are errors. This does not scan chunks, entities, or arbitrary mod-owned item containers. */
    public static void validateWorld(Collection<PlayerProfile> profiles,byte[] market,byte[] safes,byte[] antennas)throws IOException{
        var names=new HashMap<String,PlayerProfile>();
        for(var p:profiles){validateProfile(p);require(names.putIfAbsent(p.username().key(),p)==null,"Duplicate profile key");}
        Convert known=s->{require(names.containsKey(key(s)),"Unresolved named owner: "+s);return s;};
        var tokens=marketTokens(market);for(var e:tokens.entrySet())known.apply(e.getKey());
        for(var p:profiles){String token=(String)tokens.get(p.username().key());require(Objects.equals(p.marketReceipt(),token==null||token.isEmpty()?null:PlayerProfile.canonicalUuid(token)),"Market/profile receipt mismatch: "+p.username().key());contacts(p,known,p.username(),p.revision());}
        pressure(StrictJson.object(json(market).get("next")),known);
        convertSafeRoot(InventoryReceipt.compressed(safes),false,s->s.equals(TEST_OWNER)?s:known.apply(s),null);
        antennaOwners(json(antennas),2,known);
    }
    /** Explicit single owner field conversion in a known item/entity type; not a recursive UUID search. */
    public static TypedNbt.Tag ownerFieldFromLegacy(TypedNbt.Tag tag,String field,VerifiedIdentities ids)throws IOException{
        require(Set.of("UtopiaSafeOwner","UtopiaRefugeeOwner","UtopiaPortFinder").contains(field),"Unclassified owner field");var f=new LinkedHashMap<>(TypedNbt.children(tag));
        if(f.containsKey(field))f.put(field,string(resolve(ids,TypedNbt.uuid(f.get(field)),false)));return TypedNbt.compound(f);
    }
    public static boolean owns(TypedNbt.Tag tag,String field,Nickname name)throws IOException{return key(text(TypedNbt.get(tag,field))).equals(name.key());}
    /** Plan only. Full-world item/entity/chunk scan, launcher rename authorization and atomic multi-profile migration remain mandatory. */
    public record RenamePlan(List<PlayerProfile> profiles,byte[] market,byte[] safes,byte[] antennas){}
    public static RenamePlan previewRename(Nickname old,Nickname target,List<PlayerProfile> all,byte[] market,byte[] safes,byte[] antennas)throws IOException{
        require(!old.key().equals(target.key()),"Case-only rename requires dedicated migration");var names=new HashSet<String>();for(var p:all){validateProfile(p);require(names.add(p.username().key()),"Duplicate profile");}
        require(names.contains(old.key())&&!names.contains(target.key()),"Missing source or occupied nickname");
        validateWorld(all,market,safes,antennas);
        Convert move=s->s.equals(old.key())?target.key():s;
        var profiles=new ArrayList<PlayerProfile>();for(var p:all){var changed=contacts(p,move,p.username().key().equals(old.key())?target:p.username(),p.revision());if(!changed.equals(p)){require(p.revision()<Long.MAX_VALUE,"Revision exhausted");changed=new PlayerProfile(changed.username(),p.revision()+1,changed.balanceCents(),changed.journal(),changed.marketReceipt(),changed.boundary());}profiles.add(changed);}
        marketTokens(market);var m=json(market);var tokens=StrictJson.object(m.get("walletTokens"));require(!tokens.containsKey(target.key()),"Target already has market receipt");m.put("walletTokens",changeKeys(tokens,move));pressure(StrictJson.object(m.get("next")),s->{require(!s.equals(target.key()),"Target already owns pressure");return move.apply(s);});
        Convert safeMove=s->{require(!s.equals(target.key()),"Target already owns safe/antenna");return move.apply(s);};
        byte[] s=gzip(convertSafeRoot(InventoryReceipt.compressed(safes),false,safeMove,null));var a=json(antennas);antennaOwners(a,2,v->safeMove.apply(key(v)));
        byte[] mm=StrictJson.encode(m),aa=StrictJson.encode(a);validateWorld(profiles,mm,s,aa);return new RenamePlan(List.copyOf(profiles),mm,s,aa);
    }
}
