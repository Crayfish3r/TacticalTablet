package com.makar.utopia.shop;

import com.makar.utopia.persistence.player.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.player.Player;
import java.io.ByteArrayOutputStream;
import net.minecraft.world.item.ItemStack;

import java.io.IOException;
import java.util.*;

/** Adapter for already validated candidate snapshots. Intentionally not called by current gameplay.
 * Existing Market/Antennas/Safes authorization, InventoryPlan and journal validation stay upstream.
 * Runtime activation also needs a fail-stop lifecycle and name-based ownership migration. */
final class Stage02TransactionImages {
    private Stage02TransactionImages() {}
    static Stage02InventoryImage.Candidate vanilla(ServerPlayer player,Nickname username,UUID transaction,Map<Integer,ItemStack> changes) throws IOException {
        return Stage02InventoryImage.build(player,username,transaction,changes);
    }
    /** Convert the existing business journal without dropping unknown NBT or touching its caller copy. */
    static PlayerProfile nextProfile(PlayerProfile old,long cents,CompoundTag journal,UUID txn,
                                     Set<TransactionCoordinator.Store> participants) throws IOException {
        if(old.revision()==Long.MAX_VALUE||cents<0||journal==null||txn==null) throw new IOException("Invalid profile candidate");
        var next=journal.copy();
        if(participants.contains(TransactionCoordinator.Store.SAFES)) next.putUUID("safeTxn054",txn);
        if(participants.contains(TransactionCoordinator.Store.ANTENNAS)) next.putUUID("antennaTxn",txn);
        if(!StoryRework.valid(next)||!NewPlayerExperience.validCompletion(next)) throw new IOException("Invalid story journal candidate");
        var bytes=new ByteArrayOutputStream(); NbtIo.writeCompressed(next,bytes);
        var candidate=new PlayerProfile(old.username(),old.revision()+1,cents,InventoryReceipt.compressed(bytes.toByteArray()),
                participants.contains(TransactionCoordinator.Store.MARKET)?txn:old.marketReceipt(),old.boundary());
        return PlayerProfile.decode(candidate.encode());
    }
    /** Future live entry point. The caller must enforce the exclusive fail-stop lifecycle.
     * installStores must only publish already validated RAM snapshots, not perform I/O or notify clients.
     * Never map an exception after prepare to an ordinary rejected purchase. */
    static TransactionCoordinator.Outcome commit(TransactionCoordinator coordinator,ServerPlayer player,
            PlayerProfile expected,PlayerProfile next,UUID txn,Map<Integer,ItemStack> changes,
            Map<TransactionCoordinator.Store,byte[]> images,TransactionCoordinator.LivePublication installStores) throws IOException {
        Objects.requireNonNull(installStores);
        if(!player.server.isSameThread()) throw new IOException("Wrong server thread");
        var frozen=new HashMap<Integer,ItemStack>();
        var originals=new HashMap<Integer,CompoundTag>();
        for(var e:changes.entrySet()) {
            if(e.getKey()==null||e.getKey()<0||e.getKey()>=player.getInventory().getContainerSize()||e.getValue()==null)
                throw new IOException("Invalid planned inventory slot");
            ItemStack copy=e.getValue().copy();
            if(!copy.save(new CompoundTag()).equals(e.getValue().save(new CompoundTag()))) throw new IOException("Lossy planned item copy");
            frozen.put(e.getKey(),copy);
            originals.put(e.getKey(),player.getInventory().getItem(e.getKey()).save(new CompoundTag()));
        }
        var inventory=vanilla(player,expected.username(),txn,frozen);
        return coordinator.commit(txn,player.getUUID(),inventory.priorReceipt(),expected,next,inventory.image(),images,()->{
            var forge=player.getPersistentData();
            if(forge.contains(Player.PERSISTED_NBT_TAG)&&!forge.contains(Player.PERSISTED_NBT_TAG,Tag.TAG_COMPOUND))
                throw new IOException("Invalid live persisted data");
            var persisted=forge.getCompound(Player.PERSISTED_NBT_TAG);
            if(persisted.contains("UtopiaWalletCents")||persisted.contains("UtopiaContracts")||persisted.contains(PlayerWallet.TX))
                throw new IOException("Legacy wallet appeared during transaction");
            if(persisted.contains(InventoryReceipt.KEY)&&!persisted.hasUUID(InventoryReceipt.KEY)) throw new IOException("Invalid live receipt");
            UUID prior=persisted.hasUUID(InventoryReceipt.KEY)?persisted.getUUID(InventoryReceipt.KEY):null;
            if(!Objects.equals(prior,inventory.priorReceipt())) throw new IOException("Live receipt changed");
            for(var e:originals.entrySet()) if(!e.getValue().equals(player.getInventory().getItem(e.getKey()).save(new CompoundTag())))
                throw new IOException("Live inventory changed while committing");
            var updated=persisted.copy(); updated.putUUID(InventoryReceipt.KEY,txn);
            forge.put(Player.PERSISTED_NBT_TAG,updated);
            frozen.forEach(player.getInventory()::setItem);
            player.getInventory().setChanged();
            installStores.publish();
        });
    }
    static Map<TransactionCoordinator.Store,byte[]> globals(MarketStore market,Market.Ledger ledger,
            UUID actor,UUID priorMarket,UUID transaction,Map<SafeStore.Key,SafeStore.Safe> safes,
            AntennaStore.Snapshot antennas) throws IOException {
        var images=new EnumMap<TransactionCoordinator.Store,byte[]>(TransactionCoordinator.Store.class);
        if(ledger!=null) {
            if(market==null) throw new IOException("Missing market validator");
            images.put(TransactionCoordinator.Store.MARKET,market.stage02Checkpoint(ledger,actor,priorMarket,transaction));
        }
        if(safes!=null) images.put(TransactionCoordinator.Store.SAFES,SafeStore.stage02Checkpoint(safes));
        if(antennas!=null) images.put(TransactionCoordinator.Store.ANTENNAS,AntennaStore.stage02Checkpoint(antennas));
        return images;
    }
}
