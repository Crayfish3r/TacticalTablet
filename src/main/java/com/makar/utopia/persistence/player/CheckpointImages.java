package com.makar.utopia.persistence.player;

import java.io.IOException;
import java.util.*;

/** Envelope validation in addition to the live domain validators used by the shop adapters.
 * Reject unresolved legacy prepared stores: migration must checkpoint them first. */
final class CheckpointImages {
    private CheckpointImages() {}
    static void market(byte[] bytes,UUID actor,Nickname name,UUID receipt) throws IOException {
        if(NamedOwnership.namedMarket(bytes)) {
            var tokens=NamedOwnership.marketTokens(bytes); var value=tokens.get(name.key());
            UUID actual=value==null||StrictJson.string(value).isEmpty()?null:PlayerProfile.canonicalUuid(StrictJson.string(value));
            if(!Objects.equals(actual,receipt)) throw new IOException("Named market receipt mismatch");
            return;
        }
        var root=StrictJson.object(StrictJson.parse(bytes)); StrictJson.keys(root,"next","walletTokens");
        StrictJson.object(root.get("next")); var tokens=StrictJson.object(root.get("walletTokens"));
        UUID actual=null;
        for(var e:tokens.entrySet()) {
            UUID id=PlayerProfile.canonicalUuid(e.getKey()); String token=StrictJson.string(e.getValue());
            UUID value=token.isEmpty()?null:PlayerProfile.canonicalUuid(token);
            if(id.equals(actor)) actual=value;
        }
        if(!Objects.equals(actual,receipt)) throw new IOException("Market checkpoint receipt mismatch");
    }
    static void sameOtherMarketReceipts(byte[] old,byte[] next,UUID actor,Nickname name) throws IOException {
        boolean named=NamedOwnership.namedMarket(old);
        if(named!=NamedOwnership.namedMarket(next))throw new IOException("Market schema transition requires migration");
        var a=new HashMap<>(StrictJson.object(StrictJson.object(StrictJson.parse(old)).get("walletTokens")));
        var b=new HashMap<>(StrictJson.object(StrictJson.object(StrictJson.parse(next)).get("walletTokens")));
        a.remove(named?name.key():actor.toString()); b.remove(named?name.key():actor.toString());
        if(!a.equals(b)) throw new IOException("Unrelated market receipts changed");
    }
    static void safes(byte[] bytes) throws IOException {
        if(NamedOwnership.safeVersion(bytes)==3){NamedOwnership.validateSafes(bytes);return;}
        var root=InventoryReceipt.compressed(bytes); var fields=TypedNbt.children(root);
        if(!fields.keySet().equals(Set.of("version","next"))||TypedNbt.number(fields.get("version"),3)!=2) throw new IOException("Not a stable v2 safe checkpoint");
        var next=fields.get("next"); if(next.type()!=9) throw new IOException("Invalid safe checkpoint list");
        var seq=(TypedNbt.Sequence)next.value(); if(!seq.elements().isEmpty()&&seq.elementType()!=10) throw new IOException("Invalid safe checkpoint entries");
    }
    static void antennas(byte[] bytes) throws IOException {
        if(NamedOwnership.antennaVersion(bytes)==2){NamedOwnership.validateAntennas(bytes);return;}
        var root=StrictJson.object(StrictJson.parse(bytes)); StrictJson.keys(root,"version","next");
        if(StrictJson.integer(root.get("version"))!=1) throw new IOException("Not a stable antenna checkpoint");
        var next=StrictJson.object(root.get("next")); StrictJson.keys(next,"live","legacyReturns");
        StrictJson.object(next.get("live")); StrictJson.array(next.get("legacyReturns"));
    }
}
