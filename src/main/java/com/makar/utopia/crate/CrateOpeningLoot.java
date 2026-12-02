package com.makar.utopia.crate;

import com.makar.utopia.Utopia;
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

import java.util.List;
import java.util.function.Consumer;

final class CrateOpeningLoot {
    private static final ResourceLocation TABLE = utopia("gameplay/industrial_crate_open");
    private static final ResourceLocation GUN_DROP = utopia("crate_gun");
    private static final ResourceLocation ATTACHMENT_DROP = utopia("crate_attachment");
    private static final ResourceLocation AMMO_DROP = utopia("crate_ammo");
    private static final ResourceLocation CROWBAR = utopia("crowbar");
    private static final ResourceLocation GUN_ITEM = tacz("modern_kinetic_gun");
    private static final ResourceLocation ATTACHMENT_ITEM = tacz("attachment");
    private static final ResourceLocation AMMO_ITEM = tacz("ammo");

    private record Gun(String id, int ammo, String fireMode) { }

    private static final List<Gun> GUNS = List.of(
            new Gun("db_short", 2, "BURST"), new Gun("db_long", 2, "SEMI"),
            new Gun("m870", 5, "SEMI"), new Gun("m1897", 4, "AUTO"),
            new Gun("tec_9", 20, "AUTO"), new Gun("taurus943", 7, "SEMI"),
            new Gun("glock_17", 17, "SEMI"));
    private static final List<String> ATTACHMENTS = List.of(
            "sight_sro_dot", "sight_deltapoint_pistol", "sight_fastfire_pistol", "sight_rmr_dot",
            "light_extended_mag_1", "shotgun_extended_mag_1");

    private CrateOpeningLoot() { }

    static void eject(ServerLevel level, BlockPos pos, Direction facing, RandomSource random) {
        var params = new LootParams.Builder(level)
                .withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(pos))
                .withDynamicDrop(GUN_DROP, sink -> add(sink, randomGun(random)))
                .withDynamicDrop(ATTACHMENT_DROP, sink -> add(sink, randomAttachment(random)))
                .withDynamicDrop(AMMO_DROP, sink -> add(sink, randomAmmo(random)))
                .create(LootContextParamSets.CHEST);
        var loot = level.getServer().getLootData().getLootTable(TABLE).getRandomItems(params);
        if (loot.isEmpty()) {
            ItemStack ammo = randomAmmo(random);
            loot.add(ammo.isEmpty() ? stack(CROWBAR, 1) : ammo);
        }

        Item gunItem = ForgeRegistries.ITEMS.getValue(GUN_ITEM);
        boolean gunEjected = false;
        for (ItemStack reward : loot) {
            if (reward.isEmpty()) continue;
            if (reward.getItem() == gunItem) {
                if (gunEjected) continue;
                gunEjected = true;
                reward = reward.copyWithCount(1);
            }
            ejectStack(level, pos, facing, random, reward);
        }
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

    private static ItemStack randomGun(RandomSource random) {
        ItemStack stack = stack(GUN_ITEM, 1);
        if (stack.isEmpty()) return stack;
        Gun gun = GUNS.get(random.nextInt(GUNS.size()));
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
        ItemStack stack = stack(AMMO_ITEM, random.nextIntBetweenInclusive(12, 36));
        if (!stack.isEmpty()) stack.getOrCreateTag().putString("AmmoId", "tacz:12g");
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
