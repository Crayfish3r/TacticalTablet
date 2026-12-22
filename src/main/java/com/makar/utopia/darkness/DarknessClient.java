package com.makar.utopia.darkness;

import com.makar.utopia.Utopia;
import com.makar.utopia.environment.EnvironmentSettings;
import com.makar.utopia.environment.WorldClock;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = Utopia.MOD_ID, value = Dist.CLIENT)
public final class DarknessClient {
    private static EnvironmentSettings settings;
    private static ClientLevel observedLevel;
    private static Entity observer;
    private static double exposure = 1, unadapted = 1;

    private DarknessClient() {}

    public static void receive(EnvironmentSettings snapshot, Connection source) {
        var connection = Minecraft.getInstance().getConnection();
        if (connection == null || connection.getConnection() != source) return;
        settings = snapshot;
        WorldClock.clientSettings(snapshot.cycle());
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        settings = null;
        WorldClock.clientSettings(null);
        resetEyes();
    }

    private static void resetEyes() {
        observer = null;
        observedLevel = null;
        exposure = unadapted = 1;
    }

    public static boolean hasSettings() {
        return settings != null;
    }

    public static boolean supportsSky(ClientLevel level) {
        return level.dimension().equals(Level.OVERWORLD) && level.dimensionType().hasSkyLight()
                && !level.dimensionType().hasCeiling() && !level.effects().forceBrightLightmap();
    }

    private static boolean active(Minecraft minecraft) {
        var level = minecraft.level;
        var player = minecraft.player;
        if (settings == null || level == null || player == null || !supportsSky(level)) return false;
        return !settings.darkness().respectNightVision() || !(player.hasEffect(MobEffects.NIGHT_VISION)
                || player.hasEffect(MobEffects.CONDUIT_POWER) && player.getWaterVision() > 0);
    }

    private static double smooth(double value) {
        double t = Mth.clamp(value, 0, 1);
        return t * t * (3 - 2 * t);
    }

    private static float daylight(ClientLevel level, float partialTick) {
        if (level.getSkyFlashTime() > 0) return 1;
        return Mth.clamp((level.getSkyDarken(partialTick) - 0.2f) / 0.8f, 0, 1);
    }

    private static double moonlight(ClientLevel level, float partialTick) {
        if (level.getSkyFlashTime() > 0) return 0;
        int time = Math.floorMod(level.getDayTime(), 24000);
        if (time <= 12000) return 0;
        double fade = smooth(Math.min(time - 12000, 24000 - time) / 1500.0);
        return nightLight(level, partialTick) * fade;
    }

    /** Open-sky moonlight at full night under the current weather, excluding transient flashes. */
    public static double nightLight(ClientLevel level, float partialTick) {
        var moon = settings.moon();
        if (!moon.enabled() || moon.maxIntensity() == 0) return 0;
        // Thunder replaces rain at full intensity, so the two configured minima never multiply.
        double rain = Mth.lerp(level.getRainLevel(partialTick), 1.0, moon.rainMultiplier());
        double weather = Mth.lerp(level.getThunderLevel(partialTick), rain, moon.thunderMultiplier());
        return moon.maxIntensity() * level.getMoonBrightness() * weather;
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        var minecraft = Minecraft.getInstance();
        if (minecraft.isPaused()) return;
        var camera = minecraft.getCameraEntity();
        if (!active(minecraft) || camera == null || camera.level() != minecraft.level || !settings.eyes().enabled()) {
            resetEyes();
            return;
        }
        var level = minecraft.level;
        if (observer != camera || observedLevel != level) {
            resetEyes();
            observer = camera;
            observedLevel = level;
        }
        var head = BlockPos.containing(camera.getX(), camera.getEyeY(), camera.getZ());
        if (!level.hasChunkAt(head)) return;
        double sky = Math.max(daylight(level, 1), moonlight(level, 1));
        double light = Math.max(level.getBrightness(LightLayer.BLOCK, head), level.getBrightness(LightLayer.SKY, head) * sky);
        // Filter head-level exposure first, then limit movement towards it. No restart on crossing a boundary.
        double target = smooth((light / settings.darkness().fullLight() - 0.45) / 0.5);
        exposure += 0.2 * (target - exposure);
        var eyes = settings.eyes();
        double seconds = exposure < unadapted ? eyes.darkAdaptationSeconds() : eyes.lightAdaptationSeconds();
        double step = 1 / (20 * seconds);
        unadapted += Mth.clamp(exposure - unadapted, -step, step);
    }

    /** One cache per LightTexture. No player, weather, or world queries in the pixel loop. */
    public static final class Lighting {
        private EnvironmentSettings applied;
        private double skyFactor, extra, moon;

        public boolean prepare(float partialTick, boolean dirty) {
            var minecraft = Minecraft.getInstance();
            var next = active(minecraft) ? settings : null;
            boolean changed = next != applied;
            applied = next;
            if (next == null) return changed;
            double night = moonlight(minecraft.level, partialTick);
            double sky = Math.max(daylight(minecraft.level, partialTick), night);
            // Only the lag behind current exposure costs brightness. A stable scene always
            // returns to its baseline, including intermediate levels such as a dim hallway.
            double penalty = next.eyes().enabled() ? next.eyes().maxExtraDarkness() * smooth(unadapted - exposure) : 0;
            if (!dirty && !changed && Math.abs(sky - skyFactor) < 0.001
                    && Math.abs(night - moon) < 0.001 && Math.abs(penalty - extra) < 0.001) return false;
            skyFactor = sky;
            moon = night;
            extra = penalty;
            return true;
        }

        public int shade(int block, int sky, int color) {
            if (applied == null) return color;
            var config = applied.darkness();
            if (block >= config.fullLight()) return color;
            double light = Math.max(block, sky * skyFactor);
            double shadow = 1 - smooth(light / config.fullLight());
            double strength = config.enabled() ? config.darkness() : 0;
            double gain = 1 - strength * shadow;
            // With base Darkness off, moonlight still lifts exposed skylight without boosting lamps.
            if (strength == 0 && moon > 0) gain += Math.max(0, sky * moon - block) / 15;
            gain *= 1 - extra * shadow;
            if (gain == 1) return color;
            int red = Math.min(255, (int) ((color & 255) * gain + 0.5));
            int green = Math.min(255, (int) (((color >>> 8) & 255) * gain + 0.5));
            int blue = Math.min(255, (int) (((color >>> 16) & 255) * gain + 0.5));
            return (color & 0xff000000) | (blue << 16) | (green << 8) | red;
        }
    }
}
