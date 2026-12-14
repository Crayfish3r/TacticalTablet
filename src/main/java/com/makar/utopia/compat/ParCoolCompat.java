package com.makar.utopia.compat;

import com.makar.utopia.Utopia;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.event.LootTableLoadEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = Utopia.MOD_ID)
public final class ParCoolCompat {
    private static final ResourceLocation GUIDE = ResourceLocation.fromNamespaceAndPath("parcool", "grant_parcool_guide");
    private static boolean unsupported;

    private ParCoolCompat() { }

    @SubscribeEvent
    public static void guide(LootTableLoadEvent event) {
        if (GUIDE.equals(event.getName())) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        unlock(event.getEntity());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void respawn(PlayerEvent.PlayerRespawnEvent event) {
        unlock(event.getEntity());
    }

    private static void unlock(Player player) {
        if (!(player instanceof ServerPlayer) || unsupported || !ModList.get().isLoaded("parcool")) return;
        try {
            // Same operation as ParCool 4's unlock-all command. ParCool syncs the dirty
            // capabilities itself and still checks server permissions and player toggles.
            var type = Class.forName("com.alrex.parcool.common.Parkourability");
            var ability = type.getMethod("get", Player.class).invoke(null, player);
            if (ability == null) {
                Utopia.LOGGER.warn("No ParCool capability on player {}", player.getUUID());
                return;
            }
            var skills = type.getMethod("getCapabilities").invoke(ability);
            skills.getClass().getMethod("setAll", boolean.class).invoke(skills, true);
        } catch (ReflectiveOperationException | LinkageError failure) {
            unsupported = true;
            Utopia.LOGGER.warn("Could not unlock ParCool actions. Expected the ParCool 4.0.2.0 API", failure);
        }
    }
}
