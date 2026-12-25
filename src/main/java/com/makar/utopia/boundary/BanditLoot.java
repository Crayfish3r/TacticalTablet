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

    enum Reward {
        BANDIT(60,50,10,10,5), PIER(80,60,15,15,8), FACTORY(90,70,20,20,12);
        final int ammo,powder,medical,battery,accessory;
        Reward(int ammo,int powder,int medical,int battery,int accessory) {
            this.ammo=ammo; this.powder=powder; this.medical=medical; this.battery=battery; this.accessory=accessory;
        }
    }

    static void drop(LivingDropsEvent event, UUID encounter, Reward reward) {
        var token=switch (reward) {
            case BANDIT -> com.makar.utopia.Utopia.LOOTER_TAG.get();
            case PIER -> com.makar.utopia.Utopia.PIER_GUARD_TAG.get();
            case FACTORY -> com.makar.utopia.Utopia.FACTORY_GUARD_TAG.get();
        };
        event.getDrops().clear();
        add(event,new ItemStack(token));
        extras(event,encounter,reward,100);
    }

    // Incident rewards keep the existing faction tags and configurable bonus gate.
    static void extras(LivingDropsEvent event, UUID encounter, Reward reward, int chance) {
        var npc=event.getEntity();
        var random=npc.getRandom();
        if (random.nextInt(100)>=Math.max(0,Math.min(100,chance))) return;
        if (random.nextInt(100)<reward.ammo) TacticalNpcWorldApi.equippedWeapon(npc,encounter).ifPresent(snapshot -> {
            ItemStack ammo=AmmoItemBuilder.create().setId(snapshot.ammoId()).build();
            if (!ammo.isEmpty()) add(event,ammo.copyWithCount(Math.min(ammo.getMaxStackSize(),random.nextIntBetweenInclusive(3,6))));
        });
        if (random.nextInt(100)<reward.powder) {
            var powder=new ItemStack(Items.GUNPOWDER,random.nextIntBetweenInclusive(1,3));
            com.makar.utopia.shop.Contracts.markFound(powder);
            add(event,powder);
        }
        if (random.nextInt(100)<reward.medical) optional(event,"moderndamage:sterile_gauze");
        if (random.nextInt(100)<reward.battery) optional(event,"flashlightmod:battery");
        if (random.nextInt(100)<reward.accessory) {
            var id=ACCESSORIES.get(random.nextInt(ACCESSORIES.size()));
            if (TimelessAPI.getCommonAttachmentIndex(id).isPresent()) add(event,AttachmentItemBuilder.create().setId(id).build());
        }
    }

    private static void optional(LivingDropsEvent event,String id) {
        var item=ForgeRegistries.ITEMS.getValue(ResourceLocation.tryParse(id));
        if (item!=null && item!=Items.AIR) add(event,new ItemStack(item));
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
