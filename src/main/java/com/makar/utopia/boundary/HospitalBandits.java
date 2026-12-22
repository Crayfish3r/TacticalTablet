package com.makar.utopia.boundary;

import com.makar.utopia.Utopia;
import com.makar.utopia.shop.SupplyContracts;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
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

import java.util.*;

/** One bounded hospital encounter at the shared site. No forced chunk loading and no native gear drops. */
public final class HospitalBandits {
    public static final String TOKEN="UtopiaHospitalBanditTag";
    private static final String ATTEMPT="UtopiaHospitalBanditNpc";
    private static final BlockPos CENTER=new BlockPos(217,72,-225);
    private static final List<BlockPos> SITES=List.of(new BlockPos(197,70,-210),new BlockPos(205,71,-241),new BlockPos(226,74,-221));
    private static final ResourceLocation GLOCK=ResourceLocation.fromNamespaceAndPath("tacz","glock_17");
    // DB-4 Ursus is the official TaCZ default-pack name for db_long.
    private static final ResourceLocation URSUS=ResourceLocation.fromNamespaceAndPath("tacz","db_long");
    public static boolean enabled;
    private record Encounter(UUID owner,UUID attempt,ServerLevel level) {}
    private static Encounter encounter;
    private static final Map<UUID,Integer> mobs=new HashMap<>();
    private HospitalBandits() {}
    public static boolean available() {
        return enabled && TimelessAPI.getCommonGunIndex(GLOCK).isPresent()
                && TimelessAPI.getCommonGunIndex(URSUS).isPresent();
    }
    private static ResourceLocation weapon(ServerLevel level) {
        return available()?(level.random.nextBoolean()?GLOCK:URSUS):null;
    }
    private static boolean near(ServerPlayer p) {
        return p.isAlive() && !p.isCreative() && !p.isSpectator() && CENTER.closerToCenterThan(p.position(),80);
    }
    private static void remove() {
        if (encounter!=null) for (var npc:mobs.keySet()) TacticalNpcWorldApi.remove(encounter.level(),encounter.attempt(),npc);
        mobs.clear(); encounter=null;
    }
    @SubscribeEvent public static void tick(TickEvent.LevelTickEvent event) {
        if (event.phase!=TickEvent.Phase.END || !(event.level instanceof ServerLevel level)
                || level.getGameTime()%20!=0 || !CityBoundaries.isLesetsk(level)) return;
        if (encounter!=null && encounter.level()!=level) return;
        ServerPlayer owner=null;
        if (encounter!=null) {
            owner=level.getServer().getPlayerList().getPlayer(encounter.owner());
            if (owner==null || owner.serverLevel()!=level || !near(owner) || !Objects.equals(SupplyContracts.hospitalAttempt(owner),encounter.attempt())) {
                remove(); owner=null;
            } else {
                for (var it=mobs.entrySet().iterator();it.hasNext();) {
                    var entry=it.next();
                    if (level.getEntity(entry.getKey())==null) {
                        TacticalNpcWorldApi.remove(level,encounter.attempt(),entry.getKey()); it.remove();
                    }
                }
                if (mobs.isEmpty() && SupplyContracts.hospitalMask(owner,encounter.attempt())==7) { remove(); owner=null; }
            }
        }
        if (encounter==null) {
            for (var p:level.players()) {
                if (!near(p)) continue;
                UUID attempt=SupplyContracts.hospitalAttempt(p);
                if (attempt==null || SupplyContracts.hospitalMask(p,attempt)==7) continue;
                encounter=new Encounter(p.getUUID(),attempt,level); owner=p; break;
            }
        }
        if (encounter==null || owner==null) return;
        int mask=SupplyContracts.hospitalMask(owner,encounter.attempt());
        for (int i=0;i<SITES.size();i++) if ((mask&(1<<i))==0) spawn(owner,i);
    }
    private static void spawn(ServerPlayer p,int index) {
        var level=p.serverLevel(); var site=SITES.get(index); var group=encounter;
        if (group==null || !level.isPositionEntityTicking(site) || !level.hasChunksAt(site.offset(-2,-4,-2),site.offset(2,4,2))) return;
        var gun=weapon(level); if (gun==null) return;
        var loadout=new SpawnMemberSpec(gun,TacticalNpcEntity.AmmoPolicy.INFINITE,0,OrderState.Kind.DEFEND_AREA,40,NpcDifficulty.DEFAULT);
        var result=TacticalNpcWorldApi.spawn(new WorldNpcSpawnRequest(level,Vec3.atBottomCenterOf(site),45,0,loadout,
                FireMode.SEMI,"utopia_bandits",BanditEncounters.SKIN,group.attempt(),
                feet->site.equals(BlockPos.containing(feet)),
                target->target.serverLevel()==level && near(target) && SupplyContracts.hospitalAttempt(target)!=null,
                false,true));
        if (!result.success()) return;
        if (!(level.getEntity(result.npcId()) instanceof TacticalNpcEntity npc)) {
            TacticalNpcWorldApi.remove(level,group.attempt(),result.npcId()); return;
        }
        npc.getPersistentData().putUUID(ATTEMPT,group.attempt());
        DeathCause.identify(npc,DeathCause.Role.BANDIT);
        // If the durable one-shot gate cannot be saved, remove the NPC before it can drop anything.
        if (!SupplyContracts.hospitalSpawned(p,group.attempt(),index)) {
            TacticalNpcWorldApi.remove(level,group.attempt(),npc.getUUID()); return;
        }
        mobs.put(npc.getUUID(),index);
    }
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void drops(LivingDropsEvent event) {
        var npc=event.getEntity(); var tag=npc.getPersistentData();
        if (!tag.hasUUID(ATTEMPT)) return;
        var id=tag.getUUID(ATTEMPT);
        if (!TacticalNpcWorldApi.isOwnedBy(npc,id)) return;
        event.getDrops().clear();
        if (encounter==null || !encounter.attempt().equals(id) || mobs.remove(npc.getUUID())==null) return;
        var token=new ItemStack(Utopia.LOOTER_TAG.get());
        token.getOrCreateTag().putUUID(TOKEN,id);
        token.setHoverName(Component.literal("Жетон бандита"));
        BanditLoot.add(event,token);
        TacticalNpcWorldApi.equippedWeapon(npc,id).ifPresent(snapshot->{
            var ammo=AmmoItemBuilder.create().setId(snapshot.ammoId()).build();
            if (!ammo.isEmpty()) BanditLoot.add(event,ammo.copyWithCount(Math.min(ammo.getMaxStackSize(),npc.getRandom().nextIntBetweenInclusive(3,6))));
        });
    }
    @SubscribeEvent public static void stop(ServerStoppingEvent event) { remove(); }
}
