package com.makar.utopia.client;

import com.makar.utopia.Utopia;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderNameTagEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = Utopia.MOD_ID, value = Dist.CLIENT)
public final class PlayerAppearance {
    private PlayerAppearance() { }

    @SubscribeEvent
    public static void hideName(RenderNameTagEvent event) {
        if (event.getEntity() instanceof Player && !creativeViewer()) event.setResult(Event.Result.DENY);
    }

    // TaCZ also draws inside the canceled Pre callback. Clip only that overlay's GUI pass.
    private static RenderGuiOverlayEvent.Pre clipped;
    @SubscribeEvent(priority=EventPriority.HIGHEST,receiveCanceled=true)
    public static void hideReticle(RenderGuiOverlayEvent.Pre event) {
        if (!(Minecraft.getInstance().screen instanceof TabletPrototypeScreen)
                || !event.getOverlay().id().equals(VanillaGuiOverlay.CROSSHAIR.id())) return;
        event.getGuiGraphics().enableScissor(0,0,0,0);
        clipped=event;
        event.setCanceled(true);
    }

    @SubscribeEvent(priority=EventPriority.LOWEST,receiveCanceled=true)
    public static void restoreClip(RenderGuiOverlayEvent.Pre event) {
        if (clipped!=event) return;
        clipped=null;
        event.getGuiGraphics().disableScissor();
        event.setCanceled(true);
    }

    @SubscribeEvent
    public static void hideRoster(RenderGuiOverlayEvent.Pre event) {
        if (event.getOverlay().id().equals(VanillaGuiOverlay.PLAYER_LIST.id()) && !creativeViewer()) event.setCanceled(true);
    }

    private static boolean creativeViewer() {
        var player = Minecraft.getInstance().player;
        return player != null && player.isCreative();
    }
}
