package com.makar.utopia.shop;

import com.makar.utopia.compat.FracturePointKevlar;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.List;

final class ShopCatalog {
    private static final List<String> ATTACHMENT_SLOTS =
            List.of("SCOPE", "MUZZLE", "STOCK", "GRIP", "LASER", "EXTENDED_MAG");

    record Product(ShopMenu.Category category, ResourceLocation itemId, String variant, String mode,
                   boolean oemStock, int quantity, long buyCents, long sellCents) {
        private String variantTag() {
            return switch (category) {
                case WEAPONS -> "GunId";
                case ATTACHMENTS -> "AttachmentId";
                case AMMO -> "AmmoId";
                default -> "";
            };
        }

        boolean matches(ItemStack stack, ResourceLocation item) {
            if (!itemId.equals(item)) return false;
            CompoundTag tag = stack.getTag();
            return variant.isEmpty() || (tag != null && variant.equals(tag.getString(variantTag())));
        }

        ItemStack newStack() {
            var item = ForgeRegistries.ITEMS.getValue(itemId);
            if (item == null || item == Items.AIR) return ItemStack.EMPTY;
            var stack = new ItemStack(item, quantity);
            if (!variant.isEmpty()) {
                var data = stack.getOrCreateTag();
                data.putString(variantTag(), variant);
                if (category == ShopMenu.Category.WEAPONS) {
                    data.putString("GunFireMode", mode);
                    data.putInt("GunCurrentAmmoCount", 0);
                    data.putBoolean("HasBulletInBarrel", false);
                    if (oemStock) {
                        var stock = new CompoundTag();
                        stock.putString("id", "tacz:attachment");
                        stock.putByte("Count", (byte) 1);
                        var tag = new CompoundTag();
                        tag.putString("AttachmentId", "tacz:oem_stock_unfolded");
                        tag.putBoolean("VirtualOemAttachment", true);
                        stock.put("tag", tag);
                        data.put("AttachmentSTOCK", stock);
                    }
                }
            }
            return stack;
        }
    }

    private static final List<Product> PRODUCTS = List.of(
            gun("uzi", "AUTO", true, 6000, 3600),
            gun("m1897", "AUTO", false, 7500, 4600),
            gun("db_short", "BURST", false, 4000, 2400),
            gun("db_long", "SEMI", false, 5000, 3000),
            gun("m870", "SEMI", false, 6800, 4200),
            gun("m700", "SEMI", false, 10000, 6000),
            gun("kar98", "SEMI", false, 9000, 5400),
            gun("hk_mp5a5", "AUTO", true, 8500, 5100),
            gun("tec_9", "AUTO", false, 0, 3200),
            gun("taurus943", "SEMI", false, 0, 2800),
            gun("glock_17", "SEMI", false, 0, 3600),
            gun("aa12", "SEMI", false, 0, 4800),
            attachment("sight_okp7", 1800, 1000),
            attachment("sight_pk06_pistol", 1500, 850),
            attachment("sight_rmr_dot", 1600, 900),
            attachment("sight_fastfire_pistol", 1300, 700),
            attachment("sight_deltapoint_rifle", 1600, 900),
            attachment("sight_1p87", 1900, 1100),
            attachment("sight_deltapoint_pistol", 1300, 700),
            attachment("sight_t1", 1500, 850),
            attachment("sight_t2", 1700, 950),
            attachment("sight_coyote", 1600, 900),
            attachment("sight_sro_dot", 1400, 800),
            attachment("light_extended_mag_1", 0, 1000),
            attachment("shotgun_extended_mag_1", 0, 1200),
            ammo("9mm", 30, 900, 16),
            ammo("12g", 12, 600, 25),
            ammo("30_06", 10, 850, 35),
            ammo("792x57", 10, 800, 32),
            ammo("45acp", 24, 1100, 22),
            ammo("22wmr", 24, 800, 14),
            ammo("762x39", 1, 0, 42),
            gear("minecraft:gunpowder", 0, 10),
            gear("fracturepoint:woven_kevlar", 0, 550),
            gear("utopia:crowbar", 500, 300),
            gear("packengine:fracturepoint_balaclava_eyes_mouth", 1400, 650),
            gear("fracturepoint:nvg_battery", 500, 220),
            gear("fracturepoint:simple_nvg_goggles", 9500, 4900),
            gear("packengine:fracturepoint_ratnik_helmet", 5500, 2800),
            gear("packengine:fracturepoint_balaclava_open_face", 1200, 550),
            gear("packengine:fracturepoint_balaclava_eye_slit", 1400, 650),
            gear("packengine:fracturepoint_ratnik_crew_vest", 7800, 4300),
            gear(FracturePointKevlar.ITEM.toString(), 3200, 1600),
            gear("packengine:fracturepoint_ratnik_6sh72", 4500, 2375),
            gear("packengine:fracturepoint_propital", 2200, 1000),
            gear("packengine:fracturepoint_cure", 3000, 1400),
            food("canned_salo", 400, 200),
            food("hardtack", 75, 25),
            food("energy_drink", 700, 300),
            food("vodka", 600, 250),
            food("irp", 2000, 1000));

    record Quote(long cents, boolean gun, ShopMenu.Result restriction) { }

    private ShopCatalog() { }

    static List<Product> purchases() {
        return PRODUCTS.stream().filter(product -> product.buyCents > 0 && !product.newStack().isEmpty()).toList();
    }

    static Quote quote(ItemStack stack) {
        if (stack.isEmpty()) return null;
        ResourceLocation item = ForgeRegistries.ITEMS.getKey(stack.getItem());
        for (Product product : PRODUCTS) {
            if (!product.matches(stack, item)) continue;
            long cents = product.sellCents;
            boolean gun = product.category == ShopMenu.Category.WEAPONS;
            ShopMenu.Result restriction = ShopMenu.Result.NONE;
            if (FracturePointKevlar.ITEM.equals(item)) {
                cents = FracturePointKevlar.sellPrice(stack, cents);
            } else if (stack.getMaxDamage() > 0 && !gun) {
                int remaining = Math.max(0, stack.getMaxDamage() - Math.max(0, stack.getDamageValue()));
                cents = cents * remaining / stack.getMaxDamage();
            }
            if (gun && hasInstalledAttachment(stack.getTag(), product.oemStock)) {
                restriction = ShopMenu.Result.REMOVE_ATTACHMENTS;
            } else if (product.category == ShopMenu.Category.GEAR
                    && product.itemId.getNamespace().equals("packengine") && hasGearContents(stack)) {
                restriction = ShopMenu.Result.EMPTY_GEAR;
            } else if (cents <= 0) restriction = ShopMenu.Result.NO_VALUE;
            return new Quote(cents, gun, restriction);
        }
        return null;
    }

    private static boolean hasInstalledAttachment(CompoundTag gun, boolean hasOemStock) {
        // TaCZ 1.2.0-hotfix stores each installed attachment as ItemStack.save under Attachment<TYPE>.
        for (String slot : ATTACHMENT_SLOTS) {
            String key = "Attachment" + slot;
            if (!gun.contains(key)) continue;
            if (!gun.contains(key, Tag.TAG_COMPOUND)) return true;
            var attachment = gun.getCompound(key);
            var tag = attachment.getCompound("tag");
            String id = attachment.getString("id");
            String variant = tag.getString("AttachmentId");
            if (hasOemStock && slot.equals("STOCK") && id.equals("tacz:attachment") && tag.getBoolean("VirtualOemAttachment")
                    && (variant.equals("tacz:oem_stock_unfolded") || variant.equals("tacz:oem_stock_removed"))) continue;
            if (!attachment.contains("Count", Tag.TAG_BYTE) || attachment.getByte("Count") != 0
                    || !"minecraft:air".equals(id)) return true;
        }
        return false;
    }

    private static boolean hasGearContents(ItemStack stack) {
        var tag = stack.getTag();
        if (tag != null && (!tag.getList("Items", Tag.TAG_COMPOUND).isEmpty() || !tag.getCompound("PlateData").isEmpty())) {
            return true;
        }
        return !stack.serializeNBT().getCompound("ForgeCaps").getCompound("fracturepoint:storage").isEmpty();
    }

    /** Retain display fields without sending unrelated player-supplied NBT. */
    static ItemStack icon(ItemStack stack) {
        ResourceLocation item = ForgeRegistries.ITEMS.getKey(stack.getItem());
        for (Product product : PRODUCTS) {
            if (!product.matches(stack, item)) continue;
            var icon = new ItemStack(stack.getItem());
            if (stack.getMaxDamage() > 0) icon.setDamageValue(stack.getDamageValue());
            if (FracturePointKevlar.ITEM.equals(item)) FracturePointKevlar.copyWear(stack, icon);
            if (!product.variant.isEmpty()) icon.getOrCreateTag().putString(product.variantTag(), product.variant);
            if (product.category == ShopMenu.Category.WEAPONS) {
                var tag = stack.getTag();
                var display = icon.getOrCreateTag();
                String mode = tag.getString("GunFireMode");
                if (mode.equals("SEMI") || mode.equals("AUTO") || mode.equals("BURST")) display.putString("GunFireMode", mode);
                display.putInt("GunCurrentAmmoCount", Math.max(0, tag.getInt("GunCurrentAmmoCount")));
                display.putBoolean("HasBulletInBarrel", tag.getBoolean("HasBulletInBarrel"));
            }
            return icon;
        }
        return ItemStack.EMPTY;
    }

    private static Product gun(String id, String mode, boolean oemStock, long buy, long sell) {
        return product(ShopMenu.Category.WEAPONS, "tacz:modern_kinetic_gun", "tacz:" + id, mode, oemStock, 1, buy, sell);
    }

    private static Product attachment(String id, long buy, long sell) {
        return product(ShopMenu.Category.ATTACHMENTS, "tacz:attachment", "tacz:" + id, "", false, 1, buy, sell);
    }

    private static Product ammo(String id, int quantity, long buy, long sell) {
        return product(ShopMenu.Category.AMMO, "tacz:ammo", "tacz:" + id, "", false, quantity, buy, sell);
    }

    private static Product gear(String item, long buy, long sell) {
        return product(ShopMenu.Category.GEAR, item, "", "", false, 1, buy, sell);
    }

    private static Product food(String item, long buy, long sell) {
        return product(ShopMenu.Category.FOOD, "utopia:" + item, "", "", false, 1, buy, sell);
    }

    private static Product product(ShopMenu.Category category, String item, String variant, String mode,
                                   boolean oemStock, int quantity, long buy, long sell) {
        return new Product(category, ResourceLocation.tryParse(item), variant, mode, oemStock, quantity, buy, sell);
    }
}
