package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.List;
import java.util.Map;

final class ShopCatalog {
    static final long CROWBAR_BUY = 1000;
    private static final long CROWBAR_SELL = 300;
    private static final List<String> ATTACHMENT_SLOTS =
            List.of("SCOPE", "MUZZLE", "STOCK", "GRIP", "LASER", "EXTENDED_MAG");

    private enum Type {
        GUN("modern_kinetic_gun", "GunId", Map.of(
                "tacz:db_short", 2400L, "tacz:db_long", 3000L, "tacz:m870", 4200L, "tacz:m1897", 4600L,
                "tacz:tec_9", 3200L, "tacz:taurus943", 2800L, "tacz:glock_17", 3600L)),
        ATTACHMENT("attachment", "AttachmentId", Map.of(
                "tacz:sight_sro_dot", 800L, "tacz:sight_deltapoint_pistol", 700L,
                "tacz:sight_fastfire_pistol", 700L, "tacz:sight_rmr_dot", 900L,
                "tacz:light_extended_mag_1", 1000L, "tacz:shotgun_extended_mag_1", 1200L)),
        AMMO("ammo", "AmmoId", Map.of("tacz:12g", 25L));

        final ResourceLocation itemId;
        final String variantTag;
        final Map<String, Long> prices;

        Type(String path, String variantTag, Map<String, Long> prices) {
            this.itemId = ResourceLocation.fromNamespaceAndPath("tacz", path);
            this.variantTag = variantTag;
            this.prices = prices;
        }
    }

    record Quote(long cents, boolean gun, ShopMenu.Result restriction) { }

    private ShopCatalog() { }

    static Quote quote(ItemStack stack) {
        if (stack.isEmpty()) return null;
        if (stack.is(Utopia.CROWBAR.get())) {
            int max = stack.getMaxDamage();
            int remaining = Math.max(0, max - Math.max(0, stack.getDamageValue()));
            long cents = max > 0 ? CROWBAR_SELL * remaining / max : CROWBAR_SELL;
            return new Quote(cents, false, cents > 0 ? ShopMenu.Result.NONE : ShopMenu.Result.NO_VALUE);
        }
        if (!ModList.get().isLoaded("tacz") || stack.getTag() == null) return null;
        ResourceLocation itemId = ForgeRegistries.ITEMS.getKey(stack.getItem());
        for (Type type : Type.values()) {
            if (!type.itemId.equals(itemId)) continue;
            Long cents = type.prices.get(stack.getTag().getString(type.variantTag));
            if (cents == null) return null;
            var restriction = type == Type.GUN && hasInstalledAttachment(stack.getTag())
                    ? ShopMenu.Result.REMOVE_ATTACHMENTS : ShopMenu.Result.NONE;
            return new Quote(cents, type == Type.GUN, restriction);
        }
        return null;
    }

    private static boolean hasInstalledAttachment(CompoundTag gun) {
        // TaCZ 1.2.0-hotfix stores each installed attachment as ItemStack.save under Attachment<TYPE>.
        for (String slot : ATTACHMENT_SLOTS) {
            String key = "Attachment" + slot;
            if (!gun.contains(key)) continue;
            if (!gun.contains(key, Tag.TAG_COMPOUND)) return true;
            var attachment = gun.getCompound(key);
            if (!attachment.contains("Count", Tag.TAG_BYTE) || attachment.getByte("Count") != 0
                    || !"minecraft:air".equals(attachment.getString("id"))) return true;
        }
        return false;
    }

    /** Retain recognized display fields without sending unrelated player-supplied NBT. */
    static ItemStack icon(ItemStack stack) {
        var icon = new ItemStack(stack.getItem());
        if (stack.is(Utopia.CROWBAR.get())) icon.setDamageValue(stack.getDamageValue());
        var tag = stack.getTag();
        if (tag == null) return icon;
        ResourceLocation key = ForgeRegistries.ITEMS.getKey(stack.getItem());
        for (Type type : Type.values()) {
            if (!type.itemId.equals(key)) continue;
            var display = icon.getOrCreateTag();
            display.putString(type.variantTag, tag.getString(type.variantTag));
            if (type == Type.GUN) {
                String mode = tag.getString("GunFireMode");
                if (mode.equals("SEMI") || mode.equals("AUTO") || mode.equals("BURST")) display.putString("GunFireMode", mode);
                display.putInt("GunCurrentAmmoCount", Math.max(0, tag.getInt("GunCurrentAmmoCount")));
                display.putBoolean("HasBulletInBarrel", tag.getBoolean("HasBulletInBarrel"));
            }
            break;
        }
        return icon;
    }
}
