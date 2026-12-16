package com.makar.utopia.compat;

import com.makar.utopia.Utopia;
import com.makar.utopia.shop.TrainingSkill;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.event.LootTableLoadEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;

import java.lang.reflect.Method;
import java.util.function.Predicate;

@Mod.EventBusSubscriber(modid=Utopia.MOD_ID)
public final class ParCoolCompat {
    private static final ResourceLocation GUIDE=ResourceLocation.fromNamespaceAndPath("parcool","grant_parcool_guide");
    private record Api(Method get,Method capabilities,Method registry,Method getEntry,Method id,Method set,Method can) {}
    private static Api api;
    private static boolean unsupported;

    private ParCoolCompat() {}

    @SubscribeEvent
    public static void guide(LootTableLoadEvent event) {
        if (GUIDE.equals(event.getName())) event.setCanceled(true);
    }

    private static synchronized Api api() {
        if (unsupported || !ModList.get().isLoaded("parcool")) return null;
        if (api!=null) return api;
        try {
            var parkour=Class.forName("com.alrex.parcool.common.Parkourability");
            var parcool=Class.forName("com.alrex.parcool.ParCool");
            var registry=parcool.getMethod("getActionRegistry");
            var entry=Class.forName("com.alrex.parcool.api.action.ActionEntry");
            var capabilities=parkour.getMethod("getCapabilities");
            api=new Api(parkour.getMethod("get",Player.class),capabilities,registry,
                    registry.getReturnType().getMethod("get",ResourceLocation.class),entry.getMethod("id"),
                    capabilities.getReturnType().getMethod("set",entry,boolean.class),
                    capabilities.getReturnType().getMethod("can",entry));
            return api;
        } catch (ReflectiveOperationException | LinkageError failure) {
            unsupported=true;
            Utopia.LOGGER.warn("Edik requires the ParCool 4.0.2.0 API",failure);
            return null;
        }
    }

    private static Object entry(Api api,TrainingSkill skill) throws ReflectiveOperationException {
        return api.getEntry.invoke(api.registry.invoke(null),ResourceLocation.fromNamespaceAndPath("parcool",skill.id()));
    }

    public static boolean available(Player player,TrainingSkill skill) {
        var api=api();
        if (api==null) return false;
        try {
            return api.get.invoke(null,player)!=null && entry(api,skill)!=null;
        } catch (ReflectiveOperationException | LinkageError failure) {
            Utopia.LOGGER.error("Could not check the ParCool action {}",skill.id(),failure);
            return false;
        }
    }

    public static boolean apply(Player player,Predicate<TrainingSkill> learned) {
        var api=api();
        if (api==null) return false;
        try {
            var ability=api.get.invoke(null,player);
            if (ability==null) return false;
            var capabilities=api.capabilities.invoke(ability);
            for (var skill:TrainingSkill.values()) {
                var action=entry(api,skill);
                if (action!=null) api.set.invoke(capabilities,action,learned.test(skill));
            }
            return true;
        } catch (ReflectiveOperationException | LinkageError failure) {
            Utopia.LOGGER.error("Could not apply Edik's training for {}",player.getUUID(),failure);
            return false;
        }
    }

    public static boolean managed(Object action) {
        var api=api();
        if (api==null) return false;
        try {
            var id=(ResourceLocation)api.id.invoke(action);
            return id.getNamespace().equals("parcool") && TrainingSkill.find(id.getPath())!=null;
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Could not identify ParCool action",failure);
        }
    }

    public static boolean learned(Object ability,Object action) {
        var api=api();
        if (api==null) return false;
        try {
            return (boolean)api.can.invoke(api.capabilities.invoke(ability),action);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Could not read ParCool action",failure);
        }
    }
}
