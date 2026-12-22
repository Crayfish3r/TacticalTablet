package com.makar.utopia.environment;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.makar.utopia.darkness.DarknessSettings;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.common.ForgeConfigSpec;

/** One server-owned snapshot on the existing map channel. */
public record EnvironmentSettings(DarknessSettings darkness, Cycle cycle, Moonlight moon, Eyes eyes) {
    public static final EnvironmentSettings DEFAULTS = new EnvironmentSettings(DarknessSettings.DEFAULTS,
            new Cycle(true, 20, 20), new Moonlight(true, 0.30, 0.40, 0.10), new Eyes(true, 20, 2, 0.35));

    public record Cycle(boolean enabled, double dayLengthMinutes, double nightLengthMinutes) {
        public Cycle {
            check(dayLengthMinutes, 0.1, 1440);
            check(nightLengthMinutes, 0.1, 1440);
        }

        double ticks(boolean night) {
            if (!enabled) return 12000;
            return (night ? nightLengthMinutes : dayLengthMinutes) * 1200;
        }
    }

    public record Moonlight(boolean enabled, double maxIntensity, double rainMultiplier, double thunderMultiplier) {
        public Moonlight {
            check(maxIntensity, 0, 1);
            check(rainMultiplier, 0, 1);
            check(thunderMultiplier, 0, 1);
        }
    }

    public record Eyes(boolean enabled, double darkAdaptationSeconds, double lightAdaptationSeconds, double maxExtraDarkness) {
        public Eyes {
            check(darkAdaptationSeconds, 0.1, 600);
            check(lightAdaptationSeconds, 0.1, 600);
            check(maxExtraDarkness, 0, 1);
        }
    }

    private static void check(double value, double min, double max) {
        if (!Double.isFinite(value) || value < min || value > max)
            throw new IllegalArgumentException("Invalid environment parameter");
    }

    public static void define(ForgeConfigSpec.Builder builder) {
        builder.push("dayNightCycle");
        builder.define("enabled", DEFAULTS.cycle.enabled);
        builder.defineInRange("dayLengthMinutes", DEFAULTS.cycle.dayLengthMinutes, 0.1, 1440.0);
        builder.defineInRange("nightLengthMinutes", DEFAULTS.cycle.nightLengthMinutes, 0.1, 1440.0);
        builder.pop();
        builder.push("moonlight");
        builder.define("enabled", DEFAULTS.moon.enabled);
        builder.defineInRange("maxIntensity", DEFAULTS.moon.maxIntensity, 0.0, 1.0);
        builder.defineInRange("rainMultiplier", DEFAULTS.moon.rainMultiplier, 0.0, 1.0);
        builder.defineInRange("thunderMultiplier", DEFAULTS.moon.thunderMultiplier, 0.0, 1.0);
        builder.pop();
        builder.push("eyeAdaptation");
        builder.define("enabled", DEFAULTS.eyes.enabled);
        builder.defineInRange("darkAdaptationSeconds", DEFAULTS.eyes.darkAdaptationSeconds, 0.1, 600.0);
        builder.defineInRange("lightAdaptationSeconds", DEFAULTS.eyes.lightAdaptationSeconds, 0.1, 600.0);
        builder.defineInRange("maxExtraDarkness", DEFAULTS.eyes.maxExtraDarkness, 0.0, 1.0);
        builder.pop();
    }

    private static double number(CommentedConfig data, String path) {
        return data.<Number>get(path).doubleValue();
    }

    public static EnvironmentSettings read(CommentedConfig data, DarknessSettings darkness) {
        return new EnvironmentSettings(darkness,
                new Cycle(data.get("dayNightCycle.enabled"), number(data,"dayNightCycle.dayLengthMinutes"),
                        number(data,"dayNightCycle.nightLengthMinutes")),
                new Moonlight(data.get("moonlight.enabled"), number(data,"moonlight.maxIntensity"),
                        number(data,"moonlight.rainMultiplier"), number(data,"moonlight.thunderMultiplier")),
                new Eyes(data.get("eyeAdaptation.enabled"), number(data,"eyeAdaptation.darkAdaptationSeconds"),
                        number(data,"eyeAdaptation.lightAdaptationSeconds"), number(data,"eyeAdaptation.maxExtraDarkness")));
    }

    public void encode(FriendlyByteBuf out) {
        darkness.encode(out);
        out.writeByte((cycle.enabled ? 1 : 0) | (moon.enabled ? 2 : 0) | (eyes.enabled ? 4 : 0));
        out.writeDouble(cycle.dayLengthMinutes).writeDouble(cycle.nightLengthMinutes);
        out.writeDouble(moon.maxIntensity).writeDouble(moon.rainMultiplier).writeDouble(moon.thunderMultiplier);
        out.writeDouble(eyes.darkAdaptationSeconds).writeDouble(eyes.lightAdaptationSeconds).writeDouble(eyes.maxExtraDarkness);
    }

    public static EnvironmentSettings decode(FriendlyByteBuf in) {
        if (in.readableBytes() != 17 + 1 + 8 * Double.BYTES) throw new IllegalArgumentException("Invalid environment packet");
        var darkness = DarknessSettings.decode(new FriendlyByteBuf(in.readSlice(17)));
        int flags = in.readUnsignedByte();
        if ((flags & ~7) != 0) throw new IllegalArgumentException("Invalid environment flags");
        return new EnvironmentSettings(darkness, new Cycle((flags & 1) != 0, in.readDouble(), in.readDouble()),
                new Moonlight((flags & 2) != 0, in.readDouble(), in.readDouble(), in.readDouble()),
                new Eyes((flags & 4) != 0, in.readDouble(), in.readDouble(), in.readDouble()));
    }
}
