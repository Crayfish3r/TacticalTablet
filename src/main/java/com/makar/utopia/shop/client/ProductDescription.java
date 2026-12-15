package com.makar.utopia.shop.client;

import com.makar.utopia.Utopia;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IAmmo;
import com.tacz.guns.api.item.IAttachment;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.TreeSet;

final class ProductDescription {
    private ProductDescription() { }

    static Component describe(ItemStack stack) {
        var id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        if (id == null) return stack.getHoverName();
        if (stack.is(Utopia.RECEIVER.get())) return Component.translatable("tooltip.utopia.antenna");
        if (stack.is(com.makar.utopia.shop.QuestItem.MASTER_KEY.item())) return Component.translatable("tooltip.utopia.key");
        return switch (id.getNamespace()) {
            case "moderndamage" -> Component.translatable("tooltip.moderndamage." + id.getPath());
            case "tacz" -> TaCZ.describe(stack);
            default -> info(id.getPath());
        };
    }

    private static Component info(String key, Object... args) {
        return Component.translatable("shop.utopia.info." + key, args);
    }

    // Keep references to the optional mod out of the screen and ordinary item descriptions.
    private static final class TaCZ {
        static Component describe(ItemStack stack) {
            try {
                var gun = IGun.getIGunOrNull(stack);
                if (gun != null) {
                    var index = TimelessAPI.getCommonGunIndex(gun.getGunId(stack)).orElseThrow();
                    var ammo = AmmoItemBuilder.create().setId(index.getGunData().getAmmoId()).build();
                    return info("gun", ammo.getHoverName(), gun.getCurrentAmmoCount(stack)
                            + (gun.hasBulletInBarrel(stack) ? 1 : 0));
                }
                var attachment = IAttachment.getIAttachmentOrNull(stack);
                var ammo = IAmmo.getIAmmoOrNull(stack);
                if (attachment == null && ammo == null) return info("unknown");
                var names = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
                for (var entry : TimelessAPI.getAllClientGunIndex()) {
                    if (ammo != null) {
                        if (!ammo.getAmmoId(stack).equals(entry.getValue().getGunData().getAmmoId())) continue;
                    } else {
                        var base = GunItemBuilder.create().setId(entry.getKey()).build();
                        var model = IGun.getIGunOrNull(base);
                        if (model == null || !model.allowAttachmentType(base, attachment.getType(stack))
                                || !model.allowAttachment(base, stack)) continue;
                    }
                    names.add(Component.translatable(entry.getValue().getName()).getString());
                }
                if (names.isEmpty()) return info("no_matches");
                return info(attachment == null ? "ammo" : "attachment", String.join(", ", names));
            } catch (RuntimeException | LinkageError failure) {
                Utopia.LOGGER.warn("Could not read the TaCZ shop description for {}", stack, failure);
                return info("unknown");
            }
        }
    }
}
