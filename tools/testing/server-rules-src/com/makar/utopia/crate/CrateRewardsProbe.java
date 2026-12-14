package com.makar.utopia.crate;

import com.makar.utopia.Utopia;
import com.makar.utopia.shop.ShopCatalogProbe;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.HashSet;
import java.util.Set;

public final class CrateRewardsProbe {
    private static final Set<String> PISTOLS = Set.of("tacz:tec_9", "tacz:taurus943", "tacz:glock_17");
    private static final Set<String> SHOTGUNS = Set.of("tacz:db_short", "tacz:db_long", "tacz:m870", "tacz:m1897");
    private static final Set<String> AMMO = Set.of("tacz:12g", "tacz:9mm", "tacz:45acp", "tacz:792x57", "tacz:762x39", "tacz:22wmr");
    private static final Set<String> ATTACHMENTS = Set.of("tacz:sight_sro_dot", "tacz:sight_deltapoint_pistol",
            "tacz:sight_fastfire_pistol", "tacz:sight_rmr_dot", "tacz:light_extended_mag_1", "tacz:shotgun_extended_mag_1");
    private static final Set<String> SPECIAL = Set.of("fracturepoint:woven_kevlar",
            "packengine:fracturepoint_ratnik_6sh72", "packengine:fracturepoint_propital", "packengine:fracturepoint_cure");
    private static final BlockPos POS = new BlockPos(55, 80, 12);

    private CrateRewardsProbe() { }

    public static void verify(ServerLevel level) throws ReflectiveOperationException {
        verifyOpening(level);
        boolean tacz = ModList.get().isLoaded("tacz");
        boolean fracturePoint = ModList.get().isLoaded("fracturepoint");
        var guns = new HashSet<String>();
        var calibers = new HashSet<String>();
        var attachments = new HashSet<String>();
        var gear = new HashSet<String>();
        int pistols = 0, shotguns = 0, gunpowder = 0, fullPlates = 0, wornPlates = 0;
        int minAmmo = Integer.MAX_VALUE, maxAmmo = 0, minPowder = Integer.MAX_VALUE, maxPowder = 0;
        int multiple = 0, three = 0, mixedWithWornPlate = 0;
        int rolls = 30_000;
        RandomSource random = RandomSource.create(120100);
        for (int i = 0; i < rolls; i++) {
            var stacks = CrateOpeningLoot.roll(level, POS, random);
            check(!stacks.isEmpty() && stacks.size() <= 3, "one to three stacks per crate");
            if (stacks.size() >= 2) multiple++;
            if (stacks.size() == 3) three++;
            var types = new HashSet<String>();
            boolean worn = false;
            int gearInCrate = 0;
            for (ItemStack stack : stacks) {
                String id = ForgeRegistries.ITEMS.getKey(stack.getItem()).toString();
                check(types.add(id), "different types per crate");
                ShopCatalogProbe.verifyLootSale(stack);
                if (!id.equals("minecraft:gunpowder") && !id.equals("tacz:ammo")) gearInCrate++;
                if (!id.equals("tacz:ammo") && !id.equals("minecraft:gunpowder")) {
                    check(stack.getCount() == 1, "single equipment item");
                }
                switch (id) {
                    case "minecraft:gunpowder" -> {
                        gunpowder++;
                        minPowder = Math.min(minPowder, stack.getCount());
                        maxPowder = Math.max(maxPowder, stack.getCount());
                    }
                    case "utopia:crowbar" -> check(!stack.isDamaged(), "new crowbar");
                    case "tacz:ammo" -> {
                        calibers.add(stack.getTag().getString("AmmoId"));
                        minAmmo = Math.min(minAmmo, stack.getCount());
                        maxAmmo = Math.max(maxAmmo, stack.getCount());
                    }
                    case "tacz:attachment" -> attachments.add(stack.getTag().getString("AttachmentId"));
                    case "tacz:modern_kinetic_gun" -> {
                        String gun = stack.getTag().getString("GunId");
                        guns.add(gun);
                        check(stack.getTag().getInt("GunCurrentAmmoCount") > 0, "gun has native ammo tag");
                        if (PISTOLS.contains(gun)) pistols++;
                        else if (SHOTGUNS.contains(gun)) shotguns++;
                        else throw new AssertionError("Unexpected gun " + gun);
                    }
                    case "packengine:fracturepoint_kevlar_plate_level_iiia" -> {
                        if (stack.getTag() != null && stack.getTag().contains("PlateDurability")) {
                            float remaining = stack.getTag().getFloat("PlateDurability");
                            check(remaining >= 5 && remaining <= 20, "native worn plate durability");
                            worn = true;
                            wornPlates++;
                        } else {
                            fullPlates++;
                        }
                    }
                    default -> gear.add(id);
                }
            }
            check(gearInCrate <= 1, "only the original roll can award equipment");
            if (worn && types.contains("minecraft:gunpowder") && types.contains("tacz:ammo")) mixedWithWornPlate++;
        }
        check(gunpowder >= rolls * 0.39 && minPowder == 1 && maxPowder == 32, "common gunpowder in 1–32 stacks");
        check(tacz ? multiple == rolls : multiple > rolls * 0.03, "several distinct rewards");
        if (tacz) {
            check(guns.containsAll(PISTOLS) && guns.containsAll(SHOTGUNS), "all seven guns");
            check(pistols > shotguns && pistols + shotguns > rolls * 0.012 && pistols + shotguns < rolls * 0.019,
                    "original firearm odds across whole crates");
            check(calibers.equals(AMMO) && minAmmo == 1 && maxAmmo == 12, "six calibers, 1–12 rounds");
            check(attachments.equals(ATTACHMENTS), "all six attachments");
            verifyTaczIndex("getCommonGunIndex", guns);
            verifyTaczIndex("getCommonAttachmentIndex", attachments);
            verifyTaczIndex("getCommonAmmoIndex", calibers);
        } else {
            check(guns.isEmpty() && calibers.isEmpty() && attachments.isEmpty(), "optional TaCZ fallback");
        }
        if (fracturePoint) {
            check(gear.equals(SPECIAL) && wornPlates > fullPlates && fullPlates > 0, "all gear and plate conditions");
            if (tacz) check(three > rolls * 0.18 && mixedWithWornPlate > 0, "mixed gunpowder, ammo and worn gear");
        }
        else check(gear.isEmpty() && wornPlates == 0 && fullPlates == 0, "optional Fracture Point fallback");
        Utopia.LOGGER.info("CRATE_REWARDS_PROBE PASSED rolls={} multiple={} three={} mixedPlate={} pistols={} shotguns={} gunpowder={} calibers={} full={} worn={} gear={}",
                rolls, multiple, three, mixedWithWornPlate, pistols, shotguns, gunpowder, calibers.size(), fullPlates, wornPlates, gear.size());
    }

    private static void verifyOpening(ServerLevel level) {
        var block = Utopia.INDUSTRIAL_CRATE.get();
        level.setBlockAndUpdate(POS, block.defaultBlockState());
        var player = FakePlayerFactory.getMinecraft(level);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Utopia.CROWBAR.get()));
        var hit = new BlockHitResult(Vec3.atCenterOf(POS), Direction.UP, POS, false);
        check(block.use(level.getBlockState(POS), level, POS, player, InteractionHand.MAIN_HAND, hit).consumesAction(),
                "crowbar starts the opening");
        var area = new AABB(POS).inflate(2);
        check(level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "loot waits for the lid");
        level.getBlockState(POS).tick(level, POS, level.random);
        int ejected = level.getEntitiesOfClass(ItemEntity.class, area).size();
        check(ejected >= 1 && ejected <= 4, "opening ejects rewards and at most one bonus supply");
        level.getBlockState(POS).tick(level, POS, level.random);
        check(level.getEntitiesOfClass(ItemEntity.class, area).size() == ejected, "repeat tick does not duplicate loot");
    }

    private static void verifyTaczIndex(String method, Set<String> variants) throws ReflectiveOperationException {
        var api = Class.forName("com.tacz.guns.api.TimelessAPI").getMethod(method, ResourceLocation.class);
        for (String id : variants) {
            var result = (java.util.Optional<?>) api.invoke(null, ResourceLocation.tryParse(id));
            check(result.isPresent(), "TaCZ index includes " + id);
        }
    }

    private static void check(boolean passed, String scenario) {
        if (!passed) throw new AssertionError(scenario);
    }
}
