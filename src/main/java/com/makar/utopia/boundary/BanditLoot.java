package com.makar.utopia.boundary;

import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.nbt.GunItemDataAccessor;
import dev.zuma.tacticalnpc.api.TacticalNpcWorldApi;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

final class BanditLoot {
    private static final ResourceLocation BALACLAVA = ResourceLocation.fromNamespaceAndPath(
            "packengine", "fracturepoint_balaclava_eyes_mouth");

    private BanditLoot() { }

    static List<ItemStack> roll(LivingEntity npc, UUID encounter) {
        var drops = new ArrayList<ItemStack>(3);
        TacticalNpcWorldApi.equippedWeapon(npc, encounter).ifPresent(equipped -> {
            ItemStack weapon = equipped.stack();
            var gun = IGun.getIGunOrNull(weapon);
            int reserve = gun.getDummyAmmoAmount(weapon);
            // Return the same gun and loaded magazine, with ordinary player ammo handling.
            clearNpcReserve(weapon);
            weapon.setCount(1);
            drops.add(weapon);
            if (reserve > 0) {
                ItemStack ammo = AmmoItemBuilder.create().setId(equipped.ammoId()).build();
                ammo.setCount(ammoCount(reserve, ammo.getMaxStackSize()));
                if (!ammo.isEmpty()) drops.add(ammo);
            }
        });
        if (rollBalaclava(npc.getRandom())) {
            var mask = ForgeRegistries.ITEMS.getValue(BALACLAVA);
            if (mask != null) {
                var stack = new ItemStack(mask);
                if (!stack.isEmpty()) drops.add(stack);
            }
        }
        return drops;
    }

    static void clearNpcReserve(ItemStack weapon) {
        var tag = weapon.getTag();
        if (tag == null) return;
        tag.remove(GunItemDataAccessor.GUN_DUMMY_AMMO);
        tag.remove(GunItemDataAccessor.GUN_MAX_DUMMY_AMMO);
    }

    static int ammoCount(int reserve, int maxStackSize) {
        return Math.min(maxStackSize, reserve / 2 + reserve % 2);
    }

    static boolean rollBalaclava(RandomSource random) {
        return random.nextInt(5) == 0;
    }
}
