package com.makar.utopia.shop;

import com.makar.utopia.Performance;
import com.makar.utopia.persistence.player.InventoryReceipt;
import com.makar.utopia.persistence.player.Nickname;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.*;

/** Detached vanilla image builder, not a Forge event handler. Stage 04 must gate live use.
 * Inventory layout is deliberately limited to vanilla 36+4+1 slots; foreign ForgeData is preserved. */
final class Stage02InventoryImage {
    private Stage02InventoryImage() {}
    record Candidate(UUID priorReceipt,byte[] image) {
        Candidate { image=image.clone(); }
        @Override public byte[] image() { return image.clone(); }
    }
    static Candidate build(ServerPlayer player, Nickname owner, UUID txn, Map<Integer,ItemStack> changes) throws IOException {
        if(!player.server.isSameThread() || !owner.key().equals(new Nickname(player.getGameProfile().getName()).key()))
            throw new IOException("Wrong server thread or profile identity");
        if(txn==null || txn.equals(new UUID(0,0))) throw new IOException("Invalid transaction id");
        var inventory=player.getInventory();
        if(inventory.getContainerSize()!=41) throw new IOException("Unsupported inventory layout");
        // Serialize once on the server thread, without touching live slots or persistent data.
        CompoundTag root;
        long started=Performance.Time.PLAYER_SERIALIZE.start();
        try { root=NbtUtils.addCurrentDataVersion(player.saveWithoutId(new CompoundTag())).copy(); }
        finally { Performance.Time.PLAYER_SERIALIZE.end(started); }
        if(!root.hasUUID("UUID") || !player.getUUID().equals(root.getUUID("UUID")) || !root.contains("Inventory",Tag.TAG_LIST))
            throw new IOException("Invalid vanilla player image");
        ListTag original=root.getList("Inventory",Tag.TAG_COMPOUND);
        if(!original.equals(inventory.save(new ListTag()))) throw new IOException("Unexpected serialized inventory layout");
        var slots=new TreeMap<Integer,CompoundTag>();
        for(Tag element:original) {
            if(!(element instanceof CompoundTag tag)||!tag.contains("Slot",Tag.TAG_BYTE)) throw new IOException("Invalid inventory entry");
            int slot=tag.getByte("Slot")&255;
            if(!validSlot(slot)||slots.put(slot,tag.copy())!=null) throw new IOException("Unknown or duplicate inventory slot");
        }
        for(var e:changes.entrySet()) {
            if(e.getKey()==null||e.getValue()==null) throw new IOException("Null inventory change");
            int slot=nbtSlot(e.getKey()); ItemStack stack=e.getValue();
            if(stack.isEmpty()) slots.remove(slot);
            else {
                var saved=stack.save(new CompoundTag());
                // Reject a lossy capability/item round-trip rather than grant a different stack.
                if(!saved.equals(ItemStack.of(saved.copy()).save(new CompoundTag()))) throw new IOException("Lossy item serialization");
                saved.putByte("Slot",(byte)slot); slots.put(slot,saved);
            }
        }
        if(!changes.isEmpty()) {
            var next=new ListTag(); slots.values().forEach(next::add); root.put("Inventory",next);
        }
        if(root.contains("ForgeData")&&!root.contains("ForgeData",Tag.TAG_COMPOUND)) throw new IOException("Malformed ForgeData");
        var forge=root.getCompound("ForgeData");
        if(forge.contains(Player.PERSISTED_NBT_TAG)&&!forge.contains(Player.PERSISTED_NBT_TAG,Tag.TAG_COMPOUND)) throw new IOException("Malformed PlayerPersisted");
        var persisted=forge.getCompound(Player.PERSISTED_NBT_TAG);
        // Never create a competing wallet. The stage 04 migration must already have removed
        // these authoritative legacy keys before this adapter can be used.
        if(persisted.contains("UtopiaWalletCents")||persisted.contains("UtopiaContracts")||persisted.contains(PlayerWallet.TX))
            throw new IOException("Legacy wallet still present; JSON activation is not complete");
        if(persisted.contains(InventoryReceipt.KEY)&&!persisted.hasUUID(InventoryReceipt.KEY)) throw new IOException("Malformed prior inventory receipt");
        UUID prior=persisted.hasUUID(InventoryReceipt.KEY)?persisted.getUUID(InventoryReceipt.KEY):null;
        persisted.putUUID(InventoryReceipt.KEY,txn);
        forge.put(Player.PERSISTED_NBT_TAG,persisted); root.put("ForgeData",forge);
        var bytes=new ByteArrayOutputStream();
        started=Performance.Time.NBT_COMPRESS_WRITE.start();
        try { NbtIo.writeCompressed(root,bytes); }
        finally { Performance.Time.NBT_COMPRESS_WRITE.end(started); }
        byte[] image=bytes.toByteArray();
        if(!txn.equals(InventoryReceipt.read(image,player.getUUID()))) throw new IOException("Inventory receipt round-trip failed");
        return new Candidate(prior,image);
    }
    private static boolean validSlot(int s) { return s>=0&&s<36 || s>=100&&s<104 || s==150; }
    private static int nbtSlot(int index) throws IOException {
        if(index>=0&&index<36) return index;
        if(index>=36&&index<40) return 100+index-36;
        if(index==40) return 150;
        throw new IOException("Invalid inventory index");
    }
}
