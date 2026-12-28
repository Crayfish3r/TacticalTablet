package com.makar.utopia.boundary;

/** One timed visit and combat tag, measured by the connected player's monotonic server clock. */
final class ZoneTimers {
    static final int COMBAT_MILLIS=90_000;
    private CityZone zone = CityZone.OUTSIDE;
    private long updatedAt,combatUntil;
    private int remaining;
    private boolean noticePending;

    ZoneTimers(long now) {
        updatedAt = now;
    }

    CityZone zone() { return zone; }
    int remaining() { return remaining; }
    boolean noticePending() { return noticePending; }

    int remaining(CityZone queried) {
        if (combatRemaining(updatedAt)>0) return 0;
        return zone == queried ? remaining : queried.gracePeriod();
    }

    int combatRemaining(long now) {
        return (int)Math.max(0,Math.min(COMBAT_MILLIS,combatUntil-now));
    }
    boolean inCombat() { return combatRemaining(updatedAt)>0; }
    void resumeCombat(int millis,long now) {
        combatUntil=millis<=0?0:now+Math.min(millis,COMBAT_MILLIS);
    }
    void tagCombat(long now) {
        combatUntil=now+COMBAT_MILLIS;
        // A timed zone entered during combat is consumed for this visit, even after expiry.
        if (zone.gracePeriod()>0) { remaining=0; noticePending=false; }
    }
    void clearCombat() { combatUntil=0; }

    void resume(CityZone savedZone, int savedRemaining, boolean pending) {
        zone = savedZone;
        remaining = combatRemaining(updatedAt)>0?0:Math.max(0, Math.min(savedRemaining, zone.gracePeriod()));
        noticePending = remaining == 0 && pending;
    }

    void observe(long now, CityZone current) {
        if (current != zone) {
            zone = current;
            remaining = combatRemaining(now)>0?0:current.gracePeriod();
            noticePending = false;
        } else if (remaining > 0) {
            remaining = combatRemaining(now)>0?0:(int) Math.max(0, remaining - Math.max(0, now - updatedAt));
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
