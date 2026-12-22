package com.makar.utopia.darkness;

import com.makar.utopia.Utopia;
import net.minecraft.client.Minecraft;
import net.minecraft.network.Connection;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.Level;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = Utopia.MOD_ID, value = Dist.CLIENT)
public final class DarknessClient {
    private static DarknessSettings settings;

    private DarknessClient() {}

    public static void receive(DarknessSettings snapshot, Connection source) {
        var connection = Minecraft.getInstance().getConnection();
        if (connection != null && connection.getConnection() == source) settings = snapshot;
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        settings = null;
    }

    /** Returning null also invalidates a previously shaded lightmap on dimension or effect changes. */
    public static DarknessSettings activeSettings() {
        if (settings == null || !settings.enabled() || settings.darkness() == 0) return null;
        var minecraft = Minecraft.getInstance();
        var level = minecraft.level;
        var player = minecraft.player;
        if (level == null || player == null || !level.dimension().equals(Level.OVERWORLD)
                || !level.dimensionType().hasSkyLight() || level.dimensionType().hasCeiling()
                || level.effects().forceBrightLightmap()) return null;
        if (settings.respectNightVision() && (player.hasEffect(MobEffects.NIGHT_VISION)
                || player.hasEffect(MobEffects.CONDUIT_POWER) && player.getWaterVision() > 0)) return null;
        return settings;
    }

    public static float skyFactor(float partialTick) {
        var level = Minecraft.getInstance().level;
        if (level.getSkyFlashTime() > 0) return 1;
        // ClientLevel includes a 0.2 ambient floor at night. Keep it in vanilla's base colour,
        // but do not count it as daylight when deciding how much additional shade to apply.
        return Mth.clamp((level.getSkyDarken(partialTick) - 0.2f) / 0.8f, 0, 1);
    }

    /** The pixel is already gamma-corrected. Preserve alpha and the original channel ordering. */
    public static int shade(DarknessSettings config, float skyFactor, int block, int sky, int color) {
        if (config == null) return color;
        double light = Math.max(block, sky * skyFactor);
        if (light >= config.fullLight()) return color;
        double t = light / config.fullLight();
        double gain = 1 - config.darkness() * (1 - t * t * (3 - 2 * t));
        int red = (int) ((color & 255) * gain + 0.5);
        int green = (int) (((color >>> 8) & 255) * gain + 0.5);
        int blue = (int) (((color >>> 16) & 255) * gain + 0.5);
        return (color & 0xff000000) | (blue << 16) | (green << 8) | red;
    }
}
