package com.makar.utopia.environment;

import com.makar.utopia.environment.EnvironmentSettings.Cycle;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;

/** Level-local clock. DayTime 0 is 06:00, DayTime 12000 is 18:00. */
public final class WorldClock {
    private static final int HALF = 12000;
    private static final Cycle VANILLA = new Cycle(false, 10, 10);
    // Separate authorities also on the integrated server. Each field belongs to its own game thread.
    private static Cycle server = VANILLA, client = VANILLA;

    public static void serverSettings(Cycle value) { server = value == null ? VANILLA : value; }
    public static void clientSettings(Cycle value) { client = value == null ? VANILLA : value; }

    public interface Source {
        WorldClock utopia$clock();
    }

    /** Day and moon phase are zero-based. A stopped clock has infinite time to either transition. */
    public record Reading(int hour, int minute, long day, int moonPhase,
                          double secondsToDawn, double secondsToSunset) {}

    public static Reading read(Level level) {
        long time = level.getDayTime();
        Cycle cycle = level.isClientSide ? client : server;
        double position = Math.floorMod(time, 2 * HALF);
        if (level instanceof Source source) {
            var clock = source.utopia$clock();
            if (cycle.enabled() && clock.expected == time) position += clock.fraction;
        }
        int minutes = (360 + (int) (position * 60 / 1000)) % 1440;
        double day = cycle.ticks(false) / 20, night = cycle.ticks(true) / 20;
        boolean dark = position >= HALF;
        double left = (1 - (position % HALF) / HALF) * (dark ? night : day);
        boolean running = level.getGameRules().getBoolean(GameRules.RULE_DAYLIGHT);
        return new Reading(minutes / 60, minutes % 60, Math.floorDiv(time, 2 * HALF), level.getMoonPhase(),
                running ? left + (dark ? 0 : night) : Double.POSITIVE_INFINITY,
                running ? left + (dark ? day : 0) : Double.POSITIVE_INFINITY);
    }

    private long expected = Long.MIN_VALUE;
    private double elapsed, fraction;
    private Cycle previous;
    private double lastVisual, visual;

    /** Invoked exclusively for vanilla's conditional +1, after GameTime and scheduled events.
     * Accumulate real ticks within the half-day, carrying the unused time into the other rate. */
    public long advance(long vanillaNext, boolean clientSide) {
        Cycle cycle = clientSide ? client : server;
        long now = vanillaNext - 1;
        if (!cycle.enabled()) {
            previous = null;
            fraction = 0;
            return vanillaNext;
        }
        int offset = Math.floorMod(now, HALF);
        boolean night = Math.floorMod(now, 2 * HALF) >= HALF;
        double duration = cycle.ticks(night);
        boolean discontinuity = previous == null || now != expected;
        if (discontinuity || previous != cycle) {
            if (discontinuity) fraction = 0;
            elapsed = (offset + fraction) * duration / HALF;
        }
        double step = HALF / duration;
        boolean snap = previous == null || Math.abs(now - visual) > Math.max(4, step * 4);
        previous = cycle;
        elapsed += 1;
        long start = now - offset;
        if (elapsed >= duration) {
            elapsed -= duration;
            start += HALF;
            duration = cycle.ticks(!night);
        }
        double units = elapsed * HALF / duration;
        int whole = (int) units;
        fraction = units - whole;
        expected = start + whole;
        if (clientSide) {
            // Vanilla periodically corrects the integer time. Absorb small packet jitter in the
            // sky angle alone; never feed it back into the authoritative tick counter.
            double target = expected + fraction;
            lastVisual = snap ? now : visual;
            double error = target - lastVisual - step;
            visual = snap ? target : lastVisual + step + Math.max(-step * 0.5, Math.min(step * 0.5, error * 0.15));
        }
        return expected;
    }

    public float angle(DimensionType type, long time, float partialTick, boolean running) {
        if (!running || !client.enabled() || previous == null || type.hasFixedTime()
                || Math.abs(time - expected) > Math.max(4, Math.abs(visual - lastVisual) * 4))
            return type.timeOfDay(time);
        double value = lastVisual + (visual - lastVisual) * partialTick;
        long tick = (long) Math.floor(value);
        float start = type.timeOfDay(tick);
        float delta = type.timeOfDay(tick + 1) - start;
        if (delta < -0.5f) delta += 1;
        return (float) (start + delta * (value - tick));
    }
}
