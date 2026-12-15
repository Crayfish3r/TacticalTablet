package com.makar.utopia.boundary;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.AttachmentItemBuilder;
import com.tacz.guns.api.item.nbt.GunItemDataAccessor;
import dev.zuma.tacticalnpc.api.TacticalNpcWorldApi;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.event.entity.living.LivingDropsEvent;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.List;
import java.util.UUID;

final class BanditLoot {
    private static final ResourceLocation BALACLAVA = ResourceLocation.fromNamespaceAndPath(
            "packengine", "fracturepoint_balaclava_eyes_mouth");
    private static final List<ResourceLocation> ACCESSORIES = List.of("sight_okp7", "sight_t1", "sight_rmr_dot",
            "light_extended_mag_1", "shotgun_extended_mag_1", "grip_td", "sight_coyote").stream()
            .map(id -> ResourceLocation.fromNamespaceAndPath("tacz", id)).toList();

    private BanditLoot() { }

    static void drop(LivingDropsEvent event, UUID encounter, boolean bandit) {
        drop(event,encounter,bandit,100);
    }

    static void drop(LivingDropsEvent event, UUID encounter, boolean bandit, int chance) {
        var npc = event.getEntity();
        var random = npc.getRandom();
        // Both encounter types suppress native equipment drops. Do not copy NPC-only reserves.
        var equipped = TacticalNpcWorldApi.equippedWeapon(npc, encounter);
        ItemStack weapon = equipped.map(TacticalNpcWorldApi.EquippedWeapon::stack)
                .orElseGet(() -> npc.getMainHandItem().copy());
        if (IGun.getIGunOrNull(weapon) != null && (chance == 100 || random.nextInt(100)<chance)) {
            clearNpcReserve(weapon);
            weapon.setCount(1);
            add(event, weapon);
        }
        if (chance < 100) return;
        equipped.ifPresent(snapshot -> {
            ItemStack ammo = AmmoItemBuilder.create().setId(snapshot.ammoId()).build();
            if (!ammo.isEmpty()) add(event, ammo.copyWithCount(Math.min(ammo.getMaxStackSize(),
                    random.nextIntBetweenInclusive(3, 12))));
        });
        var powder = new ItemStack(Items.GUNPOWDER, random.nextIntBetweenInclusive(1, 3));
        com.makar.utopia.shop.Contracts.markFound(powder);
        add(event, powder);
        if (random.nextInt(4) == 0) {
            var id = ACCESSORIES.get(random.nextInt(ACCESSORIES.size()));
            if (TimelessAPI.getCommonAttachmentIndex(id).isPresent()) {
                add(event, AttachmentItemBuilder.create().setId(id).build());
            }
        }
        if (bandit && rollBalaclava(random)) {
            var mask = ForgeRegistries.ITEMS.getValue(BALACLAVA);
            if (mask != null) add(event, new ItemStack(mask));
        }
    }

    static void add(LivingDropsEvent event, ItemStack stack) {
        if (stack.isEmpty()) return;
        var npc = event.getEntity();
        var drop = new ItemEntity(npc.level(), npc.getX(), npc.getY(), npc.getZ(), stack);
        drop.setDefaultPickUpDelay();
        event.getDrops().add(drop);
    }

    static void clearNpcReserve(ItemStack weapon) {
        var tag = weapon.getTag();
        if (tag == null) return;
        tag.remove(GunItemDataAccessor.GUN_DUMMY_AMMO);
        tag.remove(GunItemDataAccessor.GUN_MAX_DUMMY_AMMO);
    }

    static boolean rollBalaclava(RandomSource random) {
        return random.nextInt(5) == 0;
    }
}
