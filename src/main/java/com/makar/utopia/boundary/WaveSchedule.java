package com.makar.utopia.boundary;

/** Level game time gives every observer and every server restart the same wave boundaries. */
public final class WaveSchedule {
    public static final int PERIOD_TICKS = 3 * 60 * 20;

    private long nextWave;
    private int pending;

    WaveSchedule(long gameTime) {
        nextWave = nextBoundary(gameTime);
    }

    boolean advance(long gameTime, int defenders, int capacity) {
        if (gameTime < nextWave) return false;
        nextWave = nextBoundary(gameTime);
        pending = Math.max(0, capacity - defenders);
        return true;
    }

    boolean needsDefender(int defenders, int capacity) {
        return pending > 0 && defenders < capacity;
    }

    void spawned() { pending--; }

    int remaining(long gameTime) {
        return (int) Math.max(0, nextWave - gameTime);
    }

    private static long nextBoundary(long now) {
        return now + PERIOD_TICKS - Math.floorMod(now, PERIOD_TICKS);
    }
}
