package com.makar.utopia.boundary;

import com.makar.utopia.Utopia;
import com.makar.utopia.shop.Market;
import com.makar.utopia.shop.Pressure;
import com.makar.utopia.shop.PressureRun;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.FireMode;
import dev.zuma.tacticalnpc.api.*;
import dev.zuma.tacticalnpc.core.NpcDifficulty;
import dev.zuma.tacticalnpc.core.OrderState;
import dev.zuma.tacticalnpc.entity.TacticalNpcEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDropsEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.util.UUID;
import java.util.function.BiFunction;

/** Registered only alongside the optional World NPC API. */
public final class AngryCitizen {
    private static final BlockPos HOME=new BlockPos(146,81,-72);
    private static final ResourceLocation SKIN=ResourceLocation.fromNamespaceAndPath("utopia","textures/entity/npc/angry_citizen.png");
    private static UUID active,npc;
    private static long firstHint=-1,retry;
    private static boolean secondHint,awake,prepared,usingFallback;
    private AngryCitizen() {}

    private static void clear(ServerLevel level) {
        if (npc!=null) TacticalNpcWorldApi.remove(level,active,npc);
        active=npc=null;
        firstHint=-1;
        secondHint=awake=prepared=false;
        retry=0;
    }

    @SubscribeEvent public static void stop(ServerStoppingEvent e) {
        for (var level:e.getServer().getAllLevels()) if (CityBoundaries.isLesetsk(level)) clear(level);
    }

    @SubscribeEvent public static void tick(TickEvent.LevelTickEvent e) {
        if (e.phase!=TickEvent.Phase.END || !(e.level instanceof ServerLevel level) || !CityBoundaries.isLesetsk(level)) return;
        var current=Market.pressure();
        if (current==null || !current.searching(System.currentTimeMillis())) {
            if (active!=null) clear(level);
            return;
        }
        if (!current.id().equals(active)) {
            clear(level);
            active=current.id();
        }
        var p=level.getServer().getPlayerList().getPlayer(current.owner());
        if (p==null || p.level()!=level || !p.isAlive() || p.isSpectator()
                || !Pressure.DOOR.closerToCenterThan(p.position(),48)) {
            if (npc!=null) clear(level);
            return;
        }
        long tick=level.getGameTime();
        if (firstHint<0 && Pressure.DOOR.closerToCenterThan(p.position(),10)) {
            firstHint=tick;
            p.displayClientMessage(Component.literal("Очень странный запах..."),true);
        }
        if (firstHint>=0 && !secondHint && tick-firstHint>=60) {
            secondHint=true;
            p.displayClientMessage(Component.literal("Мне это не нравится..."),true);
        }
        if (npc!=null && level.getEntity(npc)==null) npc=null;
        if (!level.hasChunkAt(HOME) || !level.hasChunkAt(Pressure.DOOR)) return;
        if (!prepared) {
            var entrance=level.getBlockState(Pressure.DOOR);
            if (entrance.getBlock() instanceof DoorBlock door && entrance.getValue(DoorBlock.OPEN))
                door.setOpen(null,level,entrance,Pressure.DOOR,false);
            prepared=true;
        }
        if (npc==null && tick>=retry && Pressure.DOOR.closerToCenterThan(p.position(),14)) spawn(level,current,tick);
        if (npc==null || awake || !Pressure.DOOR.closerToCenterThan(p.position(),7)) return;
        var state=level.getBlockState(Pressure.DOOR);
        if (state.getBlock() instanceof DoorBlock
                && state.getValue(DoorBlock.OPEN) && level.getEntity(npc) instanceof TacticalNpcEntity artist) {
            awake=true;
            artist.setInvulnerable(false);
            artist.setNoAi(false);
            level.playSound(null,artist.blockPosition(),Utopia.ROAR.get(),SoundSource.HOSTILE,1f,1f);
            if (!p.isCreative()) artist.setTarget(p);
        }
    }

    static WorldNpcSpawnResult spawnWithFallback(BiFunction<String,FireMode,WorldNpcSpawnResult> attempt) {
        var first=attempt.apply("db_short",FireMode.BURST);
        // Tactical NPC rejects the default Durin Lua script before creating an entity.
        if (first.status()!=WorldNpcSpawnResult.Status.INVALID_WEAPON) return first;
        return attempt.apply("db_long",FireMode.SEMI);
    }

    private static WorldNpcSpawnResult attempt(ServerLevel level,PressureRun current,String item,FireMode mode) {
        UUID id=current.id();
        var spec=new SpawnMemberSpec(ResourceLocation.fromNamespaceAndPath("tacz",item),
                TacticalNpcEntity.AmmoPolicy.INFINITE,0,OrderState.Kind.DEFEND_AREA,40,NpcDifficulty.DEFAULT);
        var result=TacticalNpcWorldApi.spawn(new WorldNpcSpawnRequest(level,Vec3.atBottomCenterOf(HOME),
                -55,0,spec,mode,"angry_citizen",SKIN,id,
                feet->BlockPos.containing(feet).equals(HOME),
                player->awake && id.equals(active) && player.getUUID().equals(current.owner()) && player.level()==level
                        && player.isAlive() && !player.isSpectator() && !player.isCreative(),false,true));
        if (result.status()==WorldNpcSpawnResult.Status.INVALID_WEAPON && item.equals("db_short"))
            Utopia.LOGGER.info("Artist: Tactical NPC rejected tacz:db_short ({}), trying tacz:db_long",result.diagnostic());
        if (result.success()) usingFallback=item.equals("db_long");
        return result;
    }

    private static void spawn(ServerLevel level,PressureRun current,long tick) {
        awake=false;
        var result=spawnWithFallback((item,mode)->attempt(level,current,item,mode));
        if (!result.success() || !(level.getEntity(result.npcId()) instanceof TacticalNpcEntity artist)) {
            retry=tick+100;
            Utopia.LOGGER.warn("Artist spawn failed at {} [{}]: {}",HOME,result.status(),result.diagnostic());
            return;
        }
        npc=result.npcId();
        Utopia.LOGGER.info("Artist spawned at {} with tacz:{}",HOME,usingFallback?"db_long":"db_short");
        artist.setCustomName(Component.literal("Художник"));
        artist.setCustomNameVisible(false);
        artist.getAttribute(Attributes.MAX_HEALTH).setBaseValue(30);
        artist.setHealth(30);
        artist.setNoAi(true);
        artist.setInvulnerable(true);
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void drops(LivingDropsEvent event) {
        var entity=event.getEntity();
        if (!entity.getUUID().equals(npc) || !(entity.level() instanceof ServerLevel level)
                || !TacticalNpcWorldApi.isOwnedBy(entity,active)) return;
        npc=null;
        var current=Market.pressure();
        if (!awake || current==null || !current.id().equals(active)) return;
        var owner=level.getServer().getPlayerList().getPlayer(current.owner());
        if (owner==null || owner.level()!=level || !Pressure.killed(owner,current)) return;
        var weapon=TacticalNpcWorldApi.equippedWeapon(entity,active).map(TacticalNpcWorldApi.EquippedWeapon::stack)
                .orElseGet(()->entity.getMainHandItem().copy());
        BanditLoot.clearNpcReserve(weapon);
        if (usingFallback) {
            // Ordinary player loot does not require NPC script support. Drop exactly one item.
            var reward=GunItemBuilder.create().setId(ResourceLocation.fromNamespaceAndPath("tacz","db_short"))
                    .setFireMode(FireMode.BURST).setAmmoCount(0).setAmmoInBarrel(false).build();
            if (!reward.isEmpty()) weapon=reward;
        }
        BanditLoot.add(event,weapon);
        BanditLoot.add(event,new ItemStack(Utopia.DOG_TAG.get()).setHoverName(Component.literal("Жетон • Художник")));
    }
}
