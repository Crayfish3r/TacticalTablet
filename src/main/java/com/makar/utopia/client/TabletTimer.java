package com.makar.utopia.client;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;

/** One monotonic timer per connection, independent of the screen and world ticks. */
final class TabletTimer {
    enum State { IDLE, RUNNING, PAUSED, DONE }
    record Display(State state, int minutes, int seconds) {
        boolean adjustable() { return state == State.IDLE || state == State.DONE; }
    }

    private static State state = State.IDLE;
    private static int minutes = 5;
    private static long deadline, pausedMillis;

    private TabletTimer() {}

    static void tick() {
        if (state != State.RUNNING || Util.getMillis() < deadline) return;
        state = State.DONE;
        Minecraft.getInstance().getSoundManager().play(
                SimpleSoundInstance.forUI(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.15f, 0.3f));
    }

    static Display display() {
        long left = switch (state) {
            case IDLE -> minutes * 60_000L;
            case RUNNING -> Math.max(0, deadline - Util.getMillis());
            case PAUSED -> pausedMillis;
            case DONE -> 0;
        };
        return new Display(state, minutes, (int) ((left + 999) / 1000));
    }

    static void toggle() {
        long now = Util.getMillis();
        if (state == State.RUNNING) {
            if (now >= deadline) {
                tick();
                return;
            }
            pausedMillis = deadline - now;
            state = State.PAUSED;
        } else {
            deadline = now + (state == State.PAUSED ? pausedMillis : minutes * 60_000L);
            state = State.RUNNING;
        }
    }

    static void setMinutes(int value) {
        if (state == State.RUNNING || state == State.PAUSED || value < 1 || value > 60) return;
        minutes = value;
        reset();
    }

    static void reset() {
        state = State.IDLE;
        deadline = pausedMillis = 0;
    }

    static void clear() {
        reset();
        minutes = 5;
    }
}
