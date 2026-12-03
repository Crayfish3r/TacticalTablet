package com.makar.utopia.boundary;

/** One timed visit, measured with the server's monotonic clock while a player is connected. */
final class ZoneTimers {
    private CityZone zone = CityZone.OUTSIDE;
    private long updatedAt;
    private int remaining;
    private boolean noticePending;

    ZoneTimers(long now) {
        updatedAt = now;
    }

    CityZone zone() { return zone; }
    int remaining() { return remaining; }
    boolean noticePending() { return noticePending; }

    int remaining(CityZone queried) {
        return zone == queried ? remaining : queried.gracePeriod();
    }

    void resume(CityZone savedZone, int savedRemaining, boolean pending) {
        zone = savedZone;
        remaining = Math.max(0, Math.min(savedRemaining, zone.gracePeriod()));
        noticePending = remaining == 0 && pending;
    }

    void observe(long now, CityZone current) {
        if (current != zone) {
            zone = current;
            remaining = current.gracePeriod();
            noticePending = false;
        } else if (remaining > 0) {
            remaining = (int) Math.max(0, remaining - Math.max(0, now - updatedAt));
            if (remaining == 0) noticePending = true;
        }
        updatedAt = now;
    }

    boolean consumeNotice() {
        boolean pending = noticePending;
        noticePending = false;
        return pending;
    }
}
