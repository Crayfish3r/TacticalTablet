package com.makar.utopia.boundary;

import com.makar.utopia.Utopia;
import com.makar.utopia.shop.AmbulanceQuest;
import com.tacz.guns.api.item.gun.FireMode;
import dev.zuma.tacticalnpc.api.SpawnMemberSpec;
import dev.zuma.tacticalnpc.api.TacticalNpcWorldApi;
import dev.zuma.tacticalnpc.api.WorldNpcSpawnRequest;
import dev.zuma.tacticalnpc.core.NpcDifficulty;
import dev.zuma.tacticalnpc.core.OrderState;
import dev.zuma.tacticalnpc.entity.TacticalNpcEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDropsEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Temporary World NPC. The committed crate step is the one-shot spawn gate. */
public final class AmbulanceBandit {
    private static final BlockPos SITE=new BlockPos(215,72,-279);
    private static final String ATTEMPT="AmbulanceAmbush";
    private static final SpawnMemberSpec LOADOUT=new SpawnMemberSpec(
            ResourceLocation.fromNamespaceAndPath("tacz","db_long"),TacticalNpcEntity.AmmoPolicy.INFINITE,
            0,OrderState.Kind.DEFEND_AREA,40,NpcDifficulty.DEFAULT);
    private record Encounter(UUID owner,UUID npc) {}
    private static final Map<UUID,Encounter> active=new HashMap<>();
    private static long nextLog;
    private AmbulanceBandit() {}

    public static boolean spawn(ServerPlayer p,UUID attempt) {
        var level=p.serverLevel();
        if (active.containsKey(attempt) || !level.isPositionEntityTicking(SITE)
                || !level.hasChunksAt(SITE.offset(-2,-4,-2),SITE.offset(2,4,2))) return false;
        UUID owner=p.getUUID();
        var result=TacticalNpcWorldApi.spawn(new WorldNpcSpawnRequest(level,Vec3.atBottomCenterOf(SITE),
                45,0,LOADOUT,FireMode.SEMI,"utopia_bandits",BanditEncounters.SKIN,attempt,
                feet->SITE.equals(BlockPos.containing(feet)),
                target->target.getUUID().equals(owner) && target.serverLevel()==level && target.isAlive()
                        && !target.isSpectator() && !target.isCreative() && AmbulanceQuest.ambushed(target,attempt),
                false,true));
        if (!result.success()) {
            if (level.getGameTime()>=nextLog) {
                nextLog=level.getGameTime()+600;
                Utopia.LOGGER.warn("Ambulance ambush at {} failed: {} {}",SITE,result.status(),result.diagnostic());
            }
            return false;
        }
        if (!(level.getEntity(result.npcId()) instanceof TacticalNpcEntity npc)) {
            TacticalNpcWorldApi.remove(level,attempt,result.npcId());
            return false;
        }
        npc.getPersistentData().putUUID(ATTEMPT,attempt);
        DeathCause.identify(npc,DeathCause.Role.BANDIT);
        active.put(attempt,new Encounter(owner,npc.getUUID()));
        return true;
    }

    public static void attack(ServerPlayer player,UUID attempt) {
        var encounter=active.get(attempt);
        if (encounter!=null && encounter.owner.equals(player.getUUID()) && !player.isCreative()
                && player.serverLevel().getEntity(encounter.npc) instanceof TacticalNpcEntity npc
                && TacticalNpcWorldApi.isOwnedBy(npc,attempt)) npc.setTarget(player);
    }

    public static void remove(ServerLevel level,UUID attempt) {
        var encounter=active.remove(attempt);
        if (encounter!=null) TacticalNpcWorldApi.remove(level,attempt,encounter.npc);
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void drops(LivingDropsEvent event) {
        var npc=event.getEntity();
        var tag=npc.getPersistentData();
        if (!tag.hasUUID(ATTEMPT)) return;
        var id=tag.getUUID(ATTEMPT);
        if (!TacticalNpcWorldApi.isOwnedBy(npc,id)) return;
        event.getDrops().clear();
        var encounter=active.get(id);
        if (encounter==null || !encounter.npc.equals(npc.getUUID())) return;
        active.remove(id);
        var token=new ItemStack(Utopia.LOOTER_TAG.get());
        token.getOrCreateTag().putUUID(AmbulanceQuest.BANDIT_TAG,id);
        token.setHoverName(Component.literal("Жетон бандита"));
        BanditLoot.add(event,token);
        BanditLoot.extras(event,id,BanditLoot.Reward.BANDIT,100);
    }

    @SubscribeEvent public static void tick(TickEvent.LevelTickEvent event) {
        if (active.isEmpty() || event.phase!=TickEvent.Phase.END || !(event.level instanceof ServerLevel level)
                || level.getGameTime()%20!=0 || !CityBoundaries.isLesetsk(level)) return;
        for (var it=active.entrySet().iterator();it.hasNext();) {
            var entry=it.next();
            var encounter=entry.getValue();
            var player=level.getServer().getPlayerList().getPlayer(encounter.owner);
            if (player!=null && player.serverLevel()==level && player.isAlive()
                    && SITE.closerToCenterThan(player.position(),80) && AmbulanceQuest.ambushed(player,entry.getKey())
                    && level.getEntity(encounter.npc)!=null) continue;
            TacticalNpcWorldApi.remove(level,entry.getKey(),encounter.npc);
            it.remove();
        }
    }

    @SubscribeEvent public static void stop(ServerStoppingEvent event) {
        for (var level:event.getServer().getAllLevels()) if (CityBoundaries.isLesetsk(level))
            active.forEach((id,encounter)->TacticalNpcWorldApi.remove(level,id,encounter.npc));
        active.clear();
        nextLog=0;
    }
}
