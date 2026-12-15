package com.makar.utopia.boundary;

import com.makar.utopia.Utopia;
import com.makar.utopia.shop.Shop;
import dev.zuma.tacticalnpc.entity.TacticalNpcEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import java.util.*;

@Mod.EventBusSubscriber(modid=Utopia.MOD_ID)
public final class IncidentServerProbe {
    private static int ticks;
    private static Object field(Object o,String name) throws Exception {
        var f=(o==null?Incidents.class:o.getClass()).getDeclaredField(name);
        f.setAccessible(true);
        return f.get(o);
    }
    private static void invoke(Object o,String name,Class<?> type,Object value) throws Exception {
        var m=o.getClass().getDeclaredMethod(name,type);
        m.setAccessible(true);
        m.invoke(o,value);
    }
    private static void check(boolean value,String what) {
        if (!value) throw new AssertionError(what);
    }
    @SubscribeEvent
    public static void tick(TickEvent.ServerTickEvent event) {
        if (!Boolean.getBoolean("utopia.incidentProbe") || event.phase!=TickEvent.Phase.END) return;
        try {
            var a=Objects.requireNonNull(field(null,"active"));
            var level=event.getServer().overworld();
            var sites=(Map<?,?>)field(a,"sites");
            if (++ticks==1) {
                for (Object value:sites.values()) for (var spot:((IncidentSite)value).npcs()) {
                    var p=Incidents.pos(spot);
                    level.setChunkForced(p.getX()>>4,p.getZ()>>4,true);
                    for (int x=-1;x<=1;x++) for (int z=-1;z<=1;z++)
                        level.setBlockAndUpdate(p.offset(x,-1,z),Blocks.STONE.defaultBlockState());
                }
            }
            if (ticks<80) return;
            for (var site:sites.values()) verify(a,level,(IncidentSite)site);
            Utopia.LOGGER.info("INCIDENT_SERVER_PROBE PASSED");
        } catch (Throwable t) {
            Utopia.LOGGER.error("INCIDENT_SERVER_PROBE FAILED",t);
            ticks=80;
        } finally {
            if (ticks>=80) event.getServer().halt(false);
        }
    }

    private static void verify(Object a,ServerLevel level,IncidentSite site) throws Exception {
        invoke(a,"warn",IncidentSite.class,site);
        invoke(a,"begin",int.class,10);
        var state=field(a,"state");
        var boxes=(List<?>)field(state,"boxes");
        check(boxes.size()>=site.minimum(),site.id()+" boxes");
        BlockPos box=BlockPos.of((Long)boxes.get(0));
        check(!Incidents.unlocked(level,box),"lock");
        check(Incidents.closed(Shop.Station.MARKET)==site.id().equals("market"),"closure");
        invoke(a,"advance",int.class,10);
        var npcs=(Map<?,?>)field(field(a,"mobs"),"living");
        check(npcs.size()==site.npcs().size(),site.id()+" spawned "+npcs.size());
        for (var id:List.copyOf(npcs.values())) {
            var npc=(TacticalNpcEntity)level.getEntity((UUID)id);
            var bounds=new AABB(npc.blockPosition()).inflate(2);
            npc.die(level.damageSources().genericKill());
            var tag=switch (site.owner()) {
                case "MARKET" -> Utopia.RAIDER_TAG;
                case "HILL" -> Utopia.NORTH_TAG;
                default -> Utopia.LOOTER_TAG;
            };
            check(level.getEntitiesOfClass(ItemEntity.class,bounds).stream()
                    .filter(item -> item.getItem().is(tag.get())).count()==1,"missing tag");
        }
        invoke(a,"advance",int.class,10);
        check(Incidents.unlocked(level,box) && !Incidents.closed(Shop.Station.MARKET),"victory");
        check(!Incidents.claim(level,box).isEmpty() && Incidents.claim(level,box).isEmpty(),"single loot");
        invoke(a,"finish",String.class,"probe");
        check(level.isEmptyBlock(box),"cleanup");
    }
}
