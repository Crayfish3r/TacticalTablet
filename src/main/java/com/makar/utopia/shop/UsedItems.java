package com.makar.utopia.shop;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.item.ItemStack;
import java.io.*;
import java.util.*;

/** Server-only exact ItemStack serialization. The UI receives only the existing sanitized icon. */
final class UsedItems {
    private UsedItems() {}
    private record Cached(String nbt,ItemStack stack) {}
    private static final Map<String,Cached> cache=new LinkedHashMap<>(128,0.75f,true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String,Cached> e) { return size()>UsedStock.MAX_LOTS; }
    };
    private static final Map<ShopCatalog.Product,CompoundTag> templates=new HashMap<>();
    static void clear() { cache.clear(); templates.clear(); }
    private static CompoundTag normalized(ItemStack source,int count) {
        var nbt=source.save(new CompoundTag()).copy();
        nbt.putByte("Count",(byte)count);
        if (nbt.contains("tag",10)) {
            var tag=nbt.getCompound("tag");
            boolean provenance=tag.contains(ContractItems.FOUND) || tag.contains("UtopiaPortFinder") || tag.contains("UtopiaArtistLoot");
            tag.remove(ContractItems.FOUND); tag.remove("UtopiaPortFinder"); tag.remove("UtopiaArtistLoot");
            if (provenance && tag.isEmpty()) nbt.remove("tag");
        }
        return nbt;
    }
    /** Compare complete single-unit images, including ForgeCaps, independently of bundle size. */
    static boolean requiresLot(ItemStack source,List<ShopCatalog.Product> offers) {
        if (offers.isEmpty() || source.isEmpty()) return true;
        var product=offers.get(0);
        // Input materials are consumed, even when individually named. They never enter resale.
        if (product.plate() || product.buybackOnly()) return false;
        if (product.category()==ShopMenu.Category.WEAPONS || source.getMaxDamage()>0 || source.isDamaged()
                || source.hasCustomHoverName() || bound(source)) return true;
        var nbt=normalized(source,1);
        for (var offer:offers) {
            var standard=templates.computeIfAbsent(offer,p->normalized(p.newStack(),1));
            if (!nbt.equals(standard)) return true;
        }
        return false;
    }
    /** During conversion only the native wear value may differ from a fresh plate. */
    static boolean recoverablePlate(ItemStack source,ShopCatalog.Product product) {
        var image=normalized(source,1);
        var tag=image.getCompound("tag");
        if (tag.contains("PlateDurability")) {
            tag.remove("PlateDurability");
            if (tag.isEmpty()) image.remove("tag");
        }
        return image.equals(normalized(product.newStack(),1));
    }
    static boolean preservesRemainder(ItemStack source,ItemStack rest,int count) {
        if (count==0) return rest.isEmpty();
        var expected=source.save(new CompoundTag()); expected.putByte("Count",(byte)count);
        return rest.save(new CompoundTag()).equals(expected);
    }
    static boolean bound(ItemStack stack) {
        var tag=stack.getTag();
        if (tag==null) return false;
        return SupplyContracts.bound(stack) || tag.contains(ContractItems.CARGO) || tag.contains(DocRules.KEY) || tag.contains(PortStore.KEY)
                || tag.contains(RefugeeLoot.QUEST_KEY) || tag.contains("UtopiaSafeId")
                || tag.contains("AmbulanceOrder");
    }
    static String capture(ItemStack source,int count) throws IOException {
        if (source.isEmpty() || count<1 || count>source.getCount() || count>64 || bound(source))
            throw new IOException("Invalid or bound secondary stack");
        // Preserve the actual server stack including ForgeCaps, not a reconstruction from ShopCatalog.
        // Only field-provenance tags are removed: buying an item is not finding it.
        var nbt=normalized(source,count);
        var stack=ItemStack.of(nbt.copy());
        if (stack.isEmpty() || stack.getCount()!=count || count>stack.getMaxStackSize()
                || !stack.save(new CompoundTag()).equals(nbt)) throw new IOException("Item NBT cannot be restored exactly");
        var bytes=new ByteArrayOutputStream();
        try (var out=new DataOutputStream(new OutputStream() {
            private void ensure(int length) throws IOException {
                if (length>UsedStock.MAX_BYTES-bytes.size()) throw new IOException("Secondary item exceeds NBT limit");
            }
            @Override public void write(int value) throws IOException { ensure(1); bytes.write(value); }
            @Override public void write(byte[] data,int offset,int length) throws IOException { ensure(length); bytes.write(data,offset,length); }
        })) { NbtIo.write(nbt,out); }
        byte[] raw=bytes.toByteArray();
        try (var in=new DataInputStream(new ByteArrayInputStream(raw))) {
            if (!nbt.equals(NbtIo.read(in,new net.minecraft.nbt.NbtAccounter(65536L))) || in.read()!=-1)
                throw new IOException("Secondary NBT round-trip failed");
        }
        return Base64.getEncoder().encodeToString(raw);
    }
    static ItemStack restore(String id,UsedStock.Lot lot) {
        var cached=cache.get(id);
        if (cached!=null && cached.nbt().equals(lot.nbt())) return cached.stack();
        ItemStack stack=decode(id,lot);
        cache.put(id,new Cached(lot.nbt(),stack));
        return stack;
    }
    private static ItemStack decode(String id,UsedStock.Lot lot) {
        ItemStack stack=ItemStack.EMPTY;
        try (var in=new DataInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(lot.nbt())))) {
            var nbt=NbtIo.read(in,new net.minecraft.nbt.NbtAccounter(65536L));
            if (nbt!=null && in.read()==-1) {
                var candidate=ItemStack.of(nbt.copy());
                if (!candidate.isEmpty() && candidate.getCount()==lot.units() && candidate.getCount()<=candidate.getMaxStackSize()
                        && !bound(candidate) && candidate.save(new CompoundTag()).equals(nbt)) stack=candidate;
            }
        } catch (IOException|RuntimeException ex) {
            // Retain unavailable/mod-incompatible lots in the durable ledger; do not generate replacements.
            com.makar.utopia.Utopia.LOGGER.warn("Cannot restore secondary lot {}",id,ex);
        }
        if (stack.isEmpty()) com.makar.utopia.Utopia.LOGGER.warn("Secondary lot {} is unavailable; retained in the ledger",id);
        return stack;
    }
    static ItemStack icon(Shop.Station station,String id,UsedStock.Lot lot) {
        var stack=restore(id,lot);
        if (stack.isEmpty()) return ItemStack.EMPTY;
        var icon=ShopCatalog.icon(station,stack);
        if (icon.isEmpty()) return icon;
        var tag=stack.getTag();
        if (tag!=null && tag.contains("PlateDurability",99)) {
            float value=tag.getFloat("PlateDurability");
            if (Float.isFinite(value) && value>=0 && value<=1_000_000) icon.getOrCreateTag().putFloat("PlateDurability",value);
        }
        var name=icon.getHoverName().copy();
        if (stack.hasCustomHoverName()) {
            String raw=stack.getHoverName().getString();
            var clean=new StringBuilder();
            raw.codePoints().filter(c->!Character.isISOControl(c) && c!=167).limit(48).forEach(clean::appendCodePoint);
            if (!clean.isEmpty()) name=net.minecraft.network.chat.Component.literal(clean.toString());
        }
        icon.setHoverName(net.minecraft.network.chat.Component.translatable("shop.utopia.used.title",name));
        return icon;
    }
    static ItemStack forPurchase(String id,UsedStock.Lot lot) {
        // The purchase is restored from durable bytes, not a mutable preview/cache.
        return decode(id,lot);
    }
}
