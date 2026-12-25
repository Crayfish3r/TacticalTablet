package com.makar.utopia.crate;

import com.makar.utopia.Utopia;
import com.makar.utopia.survival.SupplyRules;
import com.makar.utopia.shop.Contracts;
import com.makar.utopia.survival.Supplies;
import com.makar.utopia.compat.FracturePointKevlar;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

final class CrateOpeningLoot {
    private static final ResourceLocation TABLE = utopia("gameplay/industrial_crate_open");
    private static final ResourceLocation GUN_DROP = utopia("crate_gun");
    private static final ResourceLocation PISTOL_DROP = utopia("crate_pistol");
    private static final ResourceLocation SHOTGUN_DROP = utopia("crate_shotgun");
    private static final ResourceLocation ATTACHMENT_DROP = utopia("crate_attachment");
    private static final ResourceLocation AMMO_DROP = utopia("crate_ammo");
    private static final ResourceLocation WORN_PLATE_DROP = utopia("crate_worn_kevlar_plate");
    private static final ResourceLocation GUN_ITEM = tacz("modern_kinetic_gun");
    private static final ResourceLocation ATTACHMENT_ITEM = tacz("attachment");
    private static final ResourceLocation AMMO_ITEM = tacz("ammo");
    private static final int REWARD_TYPES = 3;
    private static final int BONUS_ATTEMPTS = 8;

    private record Gun(String id, int ammo, String fireMode) { }

    private static final List<Gun> SHOTGUNS = List.of(
            new Gun("db_short", 2, "BURST"), new Gun("db_long", 2, "SEMI"),
            new Gun("m870", 5, "SEMI"), new Gun("m1897", 4, "AUTO"));
    private static final List<Gun> PISTOLS = List.of(
            new Gun("tec_9", 20, "AUTO"), new Gun("taurus943", 7, "SEMI"),
            new Gun("glock_17", 17, "SEMI"));
    private static final List<String> ATTACHMENTS = List.of(
            "sight_sro_dot", "sight_deltapoint_pistol", "sight_fastfire_pistol", "sight_rmr_dot",
            "light_extended_mag_1", "shotgun_extended_mag_1");
    private static final List<String> AMMO = List.of("12g", "9mm", "45acp", "792x57", "762x39", "22wmr");
    private static final List<ResourceLocation> OPTIONAL_ITEMS = List.of(
            ResourceLocation.fromNamespaceAndPath("fracturepoint", "woven_kevlar"),
            FracturePointKevlar.ITEM,
            ResourceLocation.fromNamespaceAndPath("packengine", "fracturepoint_ratnik_6sh72"),
            ResourceLocation.fromNamespaceAndPath("packengine", "fracturepoint_propital"),
            ResourceLocation.fromNamespaceAndPath("packengine", "fracturepoint_cure"));

    private CrateOpeningLoot() { }

    private static final List<String> MEDICINE = List.of("sterile_gauze", "israeli_bandage",
            "pfizer_ibuprofen", "saline_iv_500ml");

    static void eject(ServerLevel level, BlockPos pos, Direction facing, RandomSource random) {
        Item gunItem = ForgeRegistries.ITEMS.getValue(GUN_ITEM);
        boolean gunEjected = false;
        var rewards=roll(level,pos,random);
        Contracts.portLoot(level,pos,rewards);
        for (ItemStack reward : rewards) {
            if (reward.isEmpty()) continue;
            if (reward.getItem() == gunItem) {
                if (gunEjected) continue;
                gunEjected = true;
                reward = reward.copyWithCount(1);
            }
            if (reward.is(Items.GUNPOWDER) || reward.is(Utopia.CROWBAR.get())) Contracts.markFound(reward);
            ejectStack(level, pos, facing, random, reward);
        }
        var extra=Supplies.loot(random,SupplyRules.Source.CRATE);
        if (!extra.isEmpty()) {
            Contracts.markFound(extra);
            ejectStack(level,pos,facing,random,extra);
        }
        int roll = random.nextInt(10);
        ItemStack bonus = ItemStack.EMPTY;
        if (roll < 2) bonus = new ItemStack(Supplies.HARDTACK.get(), random.nextIntBetweenInclusive(4,8));
        else if (roll == 2) bonus = new ItemStack(Supplies.ENERGY_DRINK.get());
        else if (roll < 6) {
            int i = random.nextInt(MEDICINE.size());
            bonus = stack(ResourceLocation.fromNamespaceAndPath("moderndamage",MEDICINE.get(i)),i == 0 ? 3 : 1);
        }
        else if (roll==6) bonus=new ItemStack(com.makar.utopia.shop.QuestItem.ELECTRIC_FUSE.item());
        else if (roll==7) bonus=new ItemStack(com.makar.utopia.shop.QuestItem.INDUSTRIAL_BATTERY.item());
        if (!bonus.isEmpty()) {
            Contracts.markFound(bonus);
            ejectStack(level,pos,facing,random,bonus);
        }
        // Independent rolls preserve the existing crate reward table and optional-mod behavior.
        if (random.nextInt(100)<35) extraLight(level,pos,facing,random,"flashlightmod:battery");
        if (random.nextInt(100)<10) extraLight(level,pos,facing,random,"flashieratmosphere:old_flashlight");
    }

    private static void extraLight(ServerLevel level,BlockPos pos,Direction facing,RandomSource random,String id) {
        var item=stack(ResourceLocation.tryParse(id),1);
        if (item.isEmpty()) return;
        Contracts.markFound(item);
        ejectStack(level,pos,facing,random,item);
    }

    static List<ItemStack> roll(ServerLevel level, BlockPos pos, RandomSource random) {
        var builder = new LootParams.Builder(level)
                .withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(pos))
                .withDynamicDrop(GUN_DROP, sink -> {
                    // Retain the original dynamic entry for existing datapacks.
                    List<Gun> pool = random.nextInt(PISTOLS.size() + SHOTGUNS.size()) < PISTOLS.size()
                            ? PISTOLS : SHOTGUNS;
                    add(sink, randomGun(random, pool));
                })
                .withDynamicDrop(PISTOL_DROP, sink -> add(sink, randomGun(random, PISTOLS)))
                .withDynamicDrop(SHOTGUN_DROP, sink -> add(sink, randomGun(random, SHOTGUNS)))
                .withDynamicDrop(ATTACHMENT_DROP, sink -> add(sink, randomAttachment(random)))
                .withDynamicDrop(AMMO_DROP, sink -> add(sink, randomAmmo(random)))
                .withDynamicDrop(WORN_PLATE_DROP, sink -> {
                    ItemStack plate = stack(FracturePointKevlar.ITEM, 1);
                    if (!plate.isEmpty()) FracturePointKevlar.addWear(plate, random);
                    add(sink, plate);
                });
        for (ResourceLocation id : OPTIONAL_ITEMS) {
            builder.withDynamicDrop(id, sink -> add(sink, stack(id, 1)));
        }
        var params = builder.create(LootContextParamSets.CHEST);
        var table = level.getServer().getLootData().getLootTable(TABLE);
        var rewards = new ArrayList<>(table.getRandomItems(params, random.nextLong()));
        if (rewards.isEmpty()) rewards.add(gunpowder(random));
        var types = new HashSet<Item>();
        rewards.forEach(stack -> types.add(stack.getItem()));
        var ammo = ForgeRegistries.ITEMS.getValue(AMMO_ITEM);
        Set<Item> supplies = ammo == null || ammo == Items.AIR ? Set.of(Items.GUNPOWDER) : Set.of(Items.GUNPOWDER, ammo);
        // Gear and weapons can only come from the original roll.
        for (int attempt = 0; attempt < BONUS_ATTEMPTS && types.size() < REWARD_TYPES
                && !types.containsAll(supplies); attempt++) {
            for (var reward : table.getRandomItems(params, random.nextLong())) {
                if (!reward.isEmpty() && supplies.contains(reward.getItem()) && types.add(reward.getItem())) rewards.add(reward);
                if (types.size() == REWARD_TYPES) break;
            }
        }
        if (types.size() == 1) {
            var extra = types.contains(Items.GUNPOWDER) ? randomAmmo(random) : gunpowder(random);
            if (!extra.isEmpty()) rewards.add(extra);
        }
        return rewards;
    }

    private static ItemStack gunpowder(RandomSource random) {
        return new ItemStack(Items.GUNPOWDER, random.nextIntBetweenInclusive(1, 32));
    }

    private static void ejectStack(ServerLevel level, BlockPos pos, Direction facing, RandomSource random, ItemStack stack) {
        double scatter = (random.nextDouble() - 0.5) * 0.16;
        double forward = 0.10 + random.nextDouble() * 0.10;
        double x = facing.getStepX() * forward - facing.getStepZ() * scatter;
        double z = facing.getStepZ() * forward + facing.getStepX() * scatter;
        var entity = new ItemEntity(level, pos.getX() + 0.5, pos.getY() + 0.875, pos.getZ() + 0.5,
                stack, x, 0.22 + random.nextDouble() * 0.12, z);
        entity.setDefaultPickUpDelay();
        if (!level.addFreshEntity(entity)) {
            Utopia.LOGGER.warn("Could not eject crate loot {} at {} in {}", stack, pos.toShortString(), level.dimension().location());
        }
    }

    private static ItemStack randomGun(RandomSource random, List<Gun> pool) {
        ItemStack stack = stack(GUN_ITEM, 1);
        if (stack.isEmpty()) return stack;
        Gun gun = pool.get(random.nextInt(pool.size()));
        var tag = stack.getOrCreateTag();
        tag.putString("GunId", tacz(gun.id).toString());
        tag.putString("GunFireMode", gun.fireMode);
        tag.putInt("GunCurrentAmmoCount", gun.ammo);
        tag.putBoolean("HasBulletInBarrel", true);
        return stack;
    }

    private static ItemStack randomAttachment(RandomSource random) {
        ItemStack stack = stack(ATTACHMENT_ITEM, 1);
        if (!stack.isEmpty()) {
            String id = ATTACHMENTS.get(random.nextInt(ATTACHMENTS.size()));
            stack.getOrCreateTag().putString("AttachmentId", tacz(id).toString());
        }
        return stack;
    }

    private static ItemStack randomAmmo(RandomSource random) {
        ItemStack stack = stack(AMMO_ITEM, random.nextIntBetweenInclusive(1, 12));
        if (!stack.isEmpty()) stack.getOrCreateTag().putString("AmmoId", tacz(AMMO.get(random.nextInt(AMMO.size()))).toString());
        return stack;
    }

    private static ItemStack stack(ResourceLocation id, int count) {
        Item item = ForgeRegistries.ITEMS.getValue(id);
        return item == null || item == Items.AIR ? ItemStack.EMPTY : new ItemStack(item, count);
    }

    private static void add(Consumer<ItemStack> sink, ItemStack stack) {
        if (!stack.isEmpty()) sink.accept(stack);
    }

    private static ResourceLocation utopia(String path) {
        return ResourceLocation.fromNamespaceAndPath(Utopia.MOD_ID, path);
    }

    private static ResourceLocation tacz(String path) {
        return ResourceLocation.fromNamespaceAndPath("tacz", path);
    }
}
