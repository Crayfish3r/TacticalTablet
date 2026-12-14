package com.makar.utopia.boundary;

import com.makar.utopia.Utopia;
import com.mojang.authlib.GameProfile;
import com.tacz.guns.api.item.IAmmo;
import com.tacz.guns.api.item.IGun;
import dev.zuma.tacticalnpc.entity.TacticalNpcEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Run in a new flat dedicated world with TaCZ, Tactical NPC and the Fracture Point pack. */
@Mod.EventBusSubscriber(modid = Utopia.MOD_ID)
public final class BanditEncountersProbe {
    private static final boolean ENABLED = Boolean.getBoolean("utopia.banditProbe");
    private static final int MARKET_X = -278;
    private static final int MARKET_Z = -210;
    private static int ticks;

    @SubscribeEvent
    public static void start(ServerStartedEvent event) {
        if (!ENABLED) return;
        ServerLevel level = event.getServer().overworld();
        int cx = MARKET_X >> 4;
        int cz = MARKET_Z >> 4;
        for (int x = cx - 3; x <= cx + 3; x++) {
            for (int z = cz - 3; z <= cz + 3; z++) level.setChunkForced(x, z, true);
        }
    }

    @SubscribeEvent
    public static void tick(TickEvent.ServerTickEvent event) {
        if (!ENABLED || event.phase != TickEvent.Phase.END || ++ticks != 60) return;
        try {
            verify(event.getServer().overworld());
            Utopia.LOGGER.info("BANDIT_ENCOUNTERS_PROBE PASSED");
        } catch (Exception | AssertionError | LinkageError failure) {
            Utopia.LOGGER.error("BANDIT_ENCOUNTERS_PROBE FAILED", failure);
        } finally {
            event.getServer().halt(false);
        }
    }

    private static void verify(ServerLevel level) throws ReflectiveOperationException {
        check(CityBoundaries.allowsBandits(level, MARKET_X, MARKET_Z), "market supports bandits");
        check(CityBoundaries.isBlackMarket(MARKET_X, MARKET_Z), "market is distinguished from neutral streets");
        check(CityBoundaries.allowsBandits(level, 224, 32) && !CityBoundaries.isBlackMarket(224, 32), "neutral streets");
        check(!CityBoundaries.allowsBandits(level, 50, 0), "Hill sanctuary");
        check(BanditConfig.NEUTRAL_CHANCE.get() == 0.15 && BanditConfig.MARKET_CHANCE.get() == 0.50,
                "default frequencies");
        RandomSource random = RandomSource.create(221);
        int masks = 0;
        for (int i = 0; i < 10_000; i++) if (BanditLoot.rollBalaclava(random)) masks++;
        check(masks > 1_850 && masks < 2_150, "20 percent mask roll");

        var active = BanditEncounters.class.getDeclaredField("active");
        active.setAccessible(true);
        var encounter = active.get(null);
        check(encounter != null, "runtime loaded the Tactical NPC API");
        var entries = BanditEncounters.class.getDeclaredField("bandits");
        entries.setAccessible(true);
        var bandits = (Map<?, ?>) entries.get(encounter);
        Class<?> sectorType = Class.forName(BanditEncounters.class.getName() + "$Sector");
        var market = sectorType.getDeclaredField("MARKET");
        market.setAccessible(true);
        var trySpawn = BanditEncounters.class.getDeclaredMethod("trySpawn", sectorType, ServerPlayer.class, List.class);
        trySpawn.setAccessible(true);
        var player = new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), "BanditProbe"));
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, MARKET_X, MARKET_Z);
        player.setPos(MARKET_X + 0.5, y, MARKET_Z + 0.5);
        for (int attempt = 0; attempt < 12 && bandits.size() < 2; attempt++) {
            trySpawn.invoke(encounter, market.get(null), player, List.of(player));
        }
        check(bandits.size() == 2, "two world NPCs spawned through Utopia");
        var iterator = bandits.keySet().iterator();
        var first = (TacticalNpcEntity) level.getEntity((UUID) iterator.next());
        var second = (TacticalNpcEntity) level.getEntity((UUID) iterator.next());
        check(first != null && second != null && first.isAlliedTo(second), "bandits from separate spawn calls are allied");
        check(first.getTeam().getName().equals("utopia_bandits"), "bandit team");
        check(first.distanceToSqr(player) >= 16 * 16, "minimum spawn distance");
        check(first.textureOverride().toString().equals("utopia:textures/entity/npc/street_bandit.png"), "original skin ID");
        check(IGun.getIGunOrNull(first.getMainHandItem()) != null, "native weapon equipped");

        var weapon = first.getMainHandItem();
        var gun = IGun.getIGunOrNull(weapon);
        check(first.ammoPolicy() == TacticalNpcEntity.AmmoPolicy.INFINITE && !first.needCheckAmmo(),
                "encounters have unlimited reloads");
        var ammoId = com.tacz.guns.api.TimelessAPI.getCommonGunIndex(gun.getGunId(weapon))
                .orElseThrow().getGunData().getAmmoId();
        var box = new AABB(BlockPos.containing(first.position())).inflate(2);
        first.die(level.damageSources().genericKill());
        var items = level.getEntitiesOfClass(ItemEntity.class, box).stream().map(ItemEntity::getItem).toList();
        var guns = items.stream().filter(stack -> IGun.getIGunOrNull(stack) != null).toList();
        check(guns.size() == 1 && guns.get(0).getCount() == 1, "one gun drops after native death");
        check(gun.getGunId(weapon).equals(gun.getGunId(guns.get(0))) && !gun.useDummyAmmo(guns.get(0)),
                "actual equipped gun drops with player ammo handling");
        var ammo = items.stream().filter(stack -> stack.getItem() instanceof IAmmo).toList();
        check(ammo.size() == 1 && ammo.get(0).getCount() <= ammo.get(0).getMaxStackSize()
                && ammo.get(0).getCount() >= 3 && ammo.get(0).getCount() <= 12
                && ((IAmmo) ammo.get(0).getItem()).getAmmoId(ammo.get(0)).equals(ammoId), "one stack of matching ammo");
        check(items.stream().anyMatch(stack -> stack.is(Items.GUNPOWDER) && stack.getCount() >= 1
                && stack.getCount() <= 3), "powder always drops");
        var maskId = net.minecraft.resources.ResourceLocation.tryParse("packengine:fracturepoint_balaclava_eyes_mouth");
        check(net.minecraftforge.registries.ForgeRegistries.ITEMS.containsKey(maskId), "balaclava is present in the modpack");

        var clear = BanditEncounters.class.getDeclaredMethod("clear");
        clear.setAccessible(true);
        var secondBox = new AABB(BlockPos.containing(second.position())).inflate(2);
        int itemsBefore = level.getEntitiesOfClass(ItemEntity.class, secondBox).size();
        clear.invoke(null);
        check(second.isRemoved() && level.getEntitiesOfClass(ItemEntity.class, secondBox).size() == itemsBefore,
                "cleanup discards the survivor without loot");
    }

    private static void check(boolean passed, String scenario) {
        if (!passed) throw new AssertionError(scenario);
    }

    private BanditEncountersProbe() { }
}
