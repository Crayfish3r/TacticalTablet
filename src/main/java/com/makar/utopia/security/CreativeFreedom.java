package com.makar.utopia.security;

import com.makar.utopia.Utopia;
import com.makar.utopia.shop.StaffMode;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = Utopia.MOD_ID)
public final class CreativeFreedom {
    private CreativeFreedom() {}

    public interface DebugConnection {
        void utopia$finishDebugLogin();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void afterLogin(PlayerEvent.PlayerLoggedInEvent event) {
        // NAME_JSON admission and StaffMode recovery run at HIGHEST.
        if (event.getEntity() instanceof ServerPlayer player && player.server.isSameThread()
                && player.connection instanceof DebugConnection debug && !player.hasDisconnected()) {
            debug.utopia$finishDebugLogin();
        }
    }

    public static boolean allowed(ServerPlayer player) {
        return player.server.isSameThread() && !(player instanceof FakePlayer)
                && player.hasPermissions(2) && player.isCreative() && !StaffMode.active(player);
    }
}
