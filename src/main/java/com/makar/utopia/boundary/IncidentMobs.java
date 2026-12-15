package com.makar.utopia.boundary;

import com.makar.utopia.Utopia;
import com.tacz.guns.api.item.gun.FireMode;
import dev.zuma.tacticalnpc.api.*;
import dev.zuma.tacticalnpc.core.NpcDifficulty;
import dev.zuma.tacticalnpc.core.OrderState;
import dev.zuma.tacticalnpc.entity.TacticalNpcEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.entity.living.LivingDropsEvent;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.*;

final class IncidentMobs {
    private final Map<Integer,UUID> living=new HashMap<>();
    private final Map<Integer,Integer> failures=new HashMap<>();

    void clear(ServerLevel level,UUID id) {
        for (var uuid:living.values()) TacticalNpcWorldApi.remove(level,id,uuid);
        living.clear();
        failures.clear();
    }

    Integer killed(LivingEntity npc,UUID id) {
        if (!TacticalNpcWorldApi.isOwnedBy(npc,id)) return null;
        var entries=living.entrySet().iterator();
        while (entries.hasNext()) {
            var entry=entries.next();
            if (!entry.getValue().equals(npc.getUUID())) continue;
            int index=entry.getKey();
            entries.remove();
            return index;
        }
        return null;
    }

    void reward(LivingDropsEvent event,UUID id,IncidentSite site) {
        if (site.shipment()) {
            BanditLoot.drop(event,id,true,site.drop());
            return;
        }
        var tag=switch (site.owner()) {
            case "HILL" -> Utopia.NORTH_TAG;
            case "MARKET" -> Utopia.RAIDER_TAG;
            default -> Utopia.LOOTER_TAG;
        };
        BanditLoot.add(event,new ItemStack(tag.get()));
        BanditLoot.drop(event,id,false,site.drop());
    }

    private static boolean range(ServerLevel level,IncidentSite site,double x,double z) {
        return site.shipment()?Math.hypot(x-site.center().get(0),z-site.center().get(2))<=100
                && CityBoundaries.allowsBandits(level,x,z):Incidents.inside(level,x,z);
    }

    boolean update(ServerLevel level,UUID id,IncidentSite site,List<Integer> remaining) {
        for (var slots=remaining.iterator();slots.hasNext();) {
            int index=slots.next();
            var p=Incidents.pos(site.npcs().get(index));
            var previous=living.get(index);
            if (previous!=null) {
                var npc=level.getEntity(previous);
                if (npc!=null && npc.isAlive() && range(level,site,npc.getX(),npc.getZ())) continue;
                TacticalNpcWorldApi.remove(level,id,previous);
                living.remove(index);
            }
            if (!level.isPositionEntityTicking(p) || !level.hasChunksAt(p.offset(-2,-4,-2),p.offset(2,4,2))) continue;
            var random=new Random(id.getLeastSignificantBits()+index*7919L);
            boolean north=!site.shipment() && site.owner().equals("HILL");
            String gun=switch (site.shipment()?"MARKET":site.owner()) {
                case "MARKET" -> random.nextBoolean()?"glock_17":"tec_9";
                case "HILL" -> random.nextBoolean()?"ak47":"m16a4";
                default -> List.of("glock_17","uzi","aa12").get(random.nextInt(3));
            };
            FireMode mode=switch (gun) {
                case "glock_17","aa12" -> FireMode.SEMI;
                case "m16a4" -> FireMode.BURST;
                default -> FireMode.AUTO;
            };
            var spec=new SpawnMemberSpec(ResourceLocation.fromNamespaceAndPath("tacz",gun),
                    TacticalNpcEntity.AmmoPolicy.INFINITE,0,OrderState.Kind.DEFEND_AREA,40,NpcDifficulty.DEFAULT);
            var skin=north?RedZoneWaves.SKINS[random.nextInt(2)]:BanditEncounters.SKIN;
            var result=TacticalNpcWorldApi.spawn(new WorldNpcSpawnRequest(level,Vec3.atBottomCenterOf(p),
                    random.nextFloat()*360,0,spec,mode,"utopia_incident",skin,id,
                    feet -> BlockPos.containing(feet).equals(p),
                    player -> player.level()==level && player.isAlive() && !(player instanceof FakePlayer)
                            && !player.isCreative() && !player.isSpectator()
                            && range(level,site,player.getX(),player.getZ()),false,true));
            if (!result.success()) {
                if (failures.merge(index,1,Integer::sum)<20) continue;
                if (site.shipment()) {
                    slots.remove();
                    continue;
                }
                Utopia.LOGGER.warn("Incident {} spawn {} failed: {} {}",site.id(),p,result.status(),result.diagnostic());
                return false;
            }
            failures.remove(index);
            DeathCause.identify(level.getEntity(result.npcId()),north?DeathCause.Role.NORTH:DeathCause.Role.BANDIT);
            living.put(index,result.npcId());
            if (north && random.nextInt(100)<30 && level.getEntity(result.npcId()) instanceof LivingEntity npc) {
                var armor=ForgeRegistries.ITEMS.getValue(ResourceLocation.tryParse("packengine:fracturepoint_ratnik_chestplate"));
                npc.setItemSlot(EquipmentSlot.CHEST,new ItemStack(armor==null || armor==Items.AIR?Items.IRON_CHESTPLATE:armor));
            }
        }
        return true;
    }
}
