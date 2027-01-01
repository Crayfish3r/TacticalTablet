package com.makar.utopia.persistence.player;

import java.io.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** A verified, reversible projection for the existing runtime domain validators. Durable owner
 * keys are names; UUIDs in the old Java records are only technical locators within this binding.
 * Never derive a binding from a packet, player name hash, or an unverified usercache. */
public final class NamedStoreProjection {
    private NamedStoreProjection() {}
    public static String key(VerifiedIdentities ids, UUID id, boolean test) throws IOException {
        if(test && NamedOwnership.TEST_UUID.equals(id)) return NamedOwnership.TEST_OWNER;
        return ids.byId(id).nickname().key();
    }
    public static UUID locator(VerifiedIdentities ids,String name,boolean test) throws IOException {
        if(test && NamedOwnership.TEST_OWNER.equals(name)) return NamedOwnership.TEST_UUID;
        NamedOwnership.key(name);
        return ids.byName(new Nickname(name)).vanillaId();
    }
    private static Map<String,Object> json(byte[] image)throws IOException{return StrictJson.object(StrictJson.parse(image));}
    public static byte[] marketToRuntime(byte[] image,VerifiedIdentities ids)throws IOException{
        var tokens=NamedOwnership.marketTokens(image);
        var root=json(image);var projected=new TreeMap<String,Object>();
        for(var e:tokens.entrySet())if(projected.put(locator(ids,e.getKey(),false).toString(),e.getValue())!=null)throw new IOException("Duplicate runtime market locator");
        var next=StrictJson.object(root.get("next"));
        if(next.get("pressure")!=null){var pressure=StrictJson.object(next.get("pressure"));pressure.put("owner",locator(ids,StrictJson.string(pressure.get("owner")),false).toString());}
        root.remove("ownerSchema");root.put("walletTokens",projected);return StrictJson.encode(root);
    }
    public static byte[] safesToRuntime(byte[] image,VerifiedIdentities ids)throws IOException{
        NamedOwnership.validateSafes(image);
        var fields=TypedNbt.children(InventoryReceipt.compressed(image));var seq=(TypedNbt.Sequence)fields.get("next").value();
        var result=new ArrayList<TypedNbt.Tag>();
        for(var t:seq.elements()){
            var f=new LinkedHashMap<>(TypedNbt.children(t));String name=StrictJson.string(f.get("owner").value());
            f.put("owner",PlayerWalletBackend.uuidTag(locator(ids,name,true)));result.add(TypedNbt.compound(f));
        }
        var root=TypedNbt.compound(Map.of("version",new TypedNbt.Tag(3,TypedNbt.number(fields.get("version"),3)==4?4:2),"next",new TypedNbt.Tag(9,new TypedNbt.Sequence(seq.elementType(),List.copyOf(result)))));
        var bytes=new ByteArrayOutputStream();try(var gzip=new GZIPOutputStream(bytes)){gzip.write(TypedNbt.write(root));}
        if(bytes.size()>TypedNbt.MAX_BYTES)throw new IOException("Safe projection size limit");return bytes.toByteArray();
    }
    public static byte[] antennasToRuntime(byte[] image,VerifiedIdentities ids)throws IOException{
        NamedOwnership.validateAntennas(image);var root=json(image);var next=StrictJson.object(root.get("next"));
        for(var entry:StrictJson.object(next.get("live")).values()){
            var a=StrictJson.object(entry);a.put("owner",locator(ids,StrictJson.string(a.get("owner")),false).toString());
        }
        root.put("version",1);return StrictJson.encode(root);
    }
}
