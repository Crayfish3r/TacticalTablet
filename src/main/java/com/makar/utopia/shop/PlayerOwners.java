package com.makar.utopia.shop;

import com.makar.utopia.persistence.player.NamedStoreProjection;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import java.io.IOException;
import java.util.UUID;

/** Explicit owner fields only. Object IDs, packet UUIDs, attempt tokens and entity IDs stay UUIDs. */
public final class PlayerOwners {
    private PlayerOwners(){}
    static String key(ServerPlayer player){
        if(!PlayerWallet.jsonActive())return player.getStringUUID();
        try{return PlayerWallet.identities().verifySession(player.getUUID(),player.getGameProfile().getName()).nickname().key();}
        catch(IOException ex){throw new IllegalStateException("Unverified owner identity",ex);}
    }
    /** Resolve an existing, owner-only block entry even while the target is offline. */
    static String blockKey(UUID locator) {
        if (!PlayerWallet.jsonActive()) return locator.toString();
        try { return NamedStoreProjection.key(PlayerWallet.identities(),locator,false); }
        catch (IOException ex) {
            PlayerWallet.reportFailure("Cannot resolve blocked player identity",ex);
            return null;
        }
    }
    public static boolean matches(UUID owner,ServerPlayer player){
        if(owner==null)return false;
        if(!PlayerWallet.jsonActive())return owner.equals(player.getUUID());
        try{return NamedStoreProjection.key(PlayerWallet.identities(),owner,false).equals(key(player));}
        catch(IOException|IllegalStateException ex){return false;}
    }
    /** A runtime owner locator is never stored as authoritative UUID in named mode. */
    public static void put(CompoundTag tag,String field,UUID owner){
        if(!PlayerWallet.jsonActive()){tag.putUUID(field,owner);return;}
        try{tag.putString(field,NamedStoreProjection.key(PlayerWallet.identities(),owner,false));}
        catch(IOException ex){throw new IllegalStateException("Unresolved durable owner",ex);}
    }
    /** Explicit legacy compatibility for known owner tags on existing items/entities. This is
     * a verified mapping, not a UUID-derived name and not authorization by the UUID alone.
     * Do not use for arbitrary NBT fields. The object's existing ID/attempt checks are mandatory. */
    public static UUID locator(CompoundTag tag,String field)throws IOException{
        if(!PlayerWallet.jsonActive()){
            if(!tag.hasUUID(field))throw new IOException("Missing legacy owner");return tag.getUUID(field);
        }
        var ids=PlayerWallet.identities();
        if(tag.hasUUID(field))return ids.byId(tag.getUUID(field)).vanillaId();
        if(!tag.contains(field,Tag.TAG_STRING))throw new IOException("Missing named owner");
        return NamedStoreProjection.locator(ids,tag.getString(field),false);
    }
    public static boolean tagMatches(CompoundTag tag,String field,UUID owner){
        if(tag==null||owner==null)return false;
        try{
            if(!PlayerWallet.jsonActive())return tag.hasUUID(field)&&owner.equals(tag.getUUID(field));
            var ids=PlayerWallet.identities();
            return NamedStoreProjection.key(ids,owner,false).equals(NamedStoreProjection.key(ids,locator(tag,field),false));
        }catch(IOException|RuntimeException ex){return false;}
    }
    public static boolean tagMatches(CompoundTag tag,String field,ServerPlayer player){
        if(tag==null)return false;
        try{return matches(locator(tag,field),player);}catch(IOException|RuntimeException ex){return false;}
    }
}
