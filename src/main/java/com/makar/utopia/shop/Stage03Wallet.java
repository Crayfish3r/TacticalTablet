package com.makar.utopia.shop;

import com.makar.utopia.persistence.player.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import java.io.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** JSON-backed alternative to PlayerWallet, deliberately not installed in the legacy facade.
 * Stage 04 must install session lifecycle, fail-stop, named runtime stores and world reconciliation. */
final class Stage03Wallet {
    private final PlayerWalletBackend backend;
    private final Map<ServerPlayer,PlayerWalletBackend.Session> sessions=new IdentityHashMap<>();
    Stage03Wallet(PlayerWalletBackend backend){this.backend=Objects.requireNonNull(backend);}
    private static void thread(ServerPlayer p)throws IOException{if(!p.server.isSameThread())throw new IOException("Wrong server thread");}
    void attach(ServerPlayer p)throws IOException{thread(p);if(sessions.containsKey(p))throw new IOException("Player already attached");sessions.put(p,backend.attach(p.getUUID(),p.getGameProfile().getName()));}
    void detach(ServerPlayer p)throws IOException{var s=session(p);backend.detach(s);sessions.remove(p);}
    private PlayerWalletBackend.Session session(ServerPlayer p)throws IOException{thread(p);var s=sessions.get(p);if(s==null||!p.getUUID().equals(s.vanillaId())||!p.getGameProfile().getName().equals(s.nickname().spelling()))throw new IOException("Missing verified player session");return s;}
    Nickname owner(ServerPlayer p)throws IOException{return session(p).nickname();}
    long balance(ServerPlayer p)throws IOException{return backend.balance(session(p));}
    PlayerProfile snapshot(ServerPlayer p)throws IOException{return backend.snapshot(session(p));}
    CompoundTag journal(ServerPlayer p)throws IOException{
        var out=new ByteArrayOutputStream();try(var gzip=new GZIPOutputStream(out)){gzip.write(TypedNbt.write(backend.journal(session(p))));}
        return NbtIo.readCompressed(new ByteArrayInputStream(out.toByteArray()));
    }
    ProfileAdministration administration(){return new ProfileAdministration(backend,InfoStats::cash);}
    /** The caller must pass the validated domain plan and an exclusive, non-I/O RAM install callback.
     * An exception after prepare is fatal to the transaction lifecycle, not an ordinary rejected action. */
    TransactionCoordinator.Outcome commit(ServerPlayer p,PlayerProfile expected,long cents,CompoundTag journal,UUID txn,
            Map<Integer,ItemStack> changes,Map<TransactionCoordinator.Store,byte[]> globals,
            TransactionCoordinator.LivePublication installStores)throws IOException{
        var session=session(p);Objects.requireNonNull(installStores);
        var next=Stage02TransactionImages.nextProfile(expected,cents,journal,txn,globals.keySet());
        var frozen=new HashMap<Integer,ItemStack>();var originals=new HashMap<Integer,CompoundTag>();
        for(var e:changes.entrySet()){
            if(e.getKey()==null||e.getKey()<0||e.getKey()>=p.getInventory().getContainerSize()||e.getValue()==null)throw new IOException("Invalid planned slot");
            var copy=e.getValue().copy();if(!copy.save(new CompoundTag()).equals(e.getValue().save(new CompoundTag())))throw new IOException("Lossy item copy");frozen.put(e.getKey(),copy);originals.put(e.getKey(),p.getInventory().getItem(e.getKey()).save(new CompoundTag()));
        }
        var image=Stage02InventoryImage.build(p,session.nickname(),txn,frozen);
        return backend.commit(session,txn,image.priorReceipt(),expected,next,image.image(),globals,()->{
            var forge=p.getPersistentData();if(forge.contains(Player.PERSISTED_NBT_TAG)&&!forge.contains(Player.PERSISTED_NBT_TAG,Tag.TAG_COMPOUND))throw new IOException("Invalid live persisted data");
            var persisted=forge.getCompound(Player.PERSISTED_NBT_TAG);
            if(persisted.contains("UtopiaWalletCents")||persisted.contains("UtopiaContracts")||persisted.contains(PlayerWallet.TX))throw new IOException("Legacy wallet appeared during transaction");
            if(persisted.contains(InventoryReceipt.KEY)&&!persisted.hasUUID(InventoryReceipt.KEY))throw new IOException("Malformed live receipt");
            UUID prior=persisted.hasUUID(InventoryReceipt.KEY)?persisted.getUUID(InventoryReceipt.KEY):null;if(!Objects.equals(prior,image.priorReceipt()))throw new IOException("Live receipt changed");
            for(var e:originals.entrySet())if(!e.getValue().equals(p.getInventory().getItem(e.getKey()).save(new CompoundTag())))throw new IOException("Live inventory changed");
            var updated=persisted.copy();updated.putUUID(InventoryReceipt.KEY,txn);forge.put(Player.PERSISTED_NBT_TAG,updated);frozen.forEach(p.getInventory()::setItem);p.getInventory().setChanged();installStores.publish();
        });
    }
}
