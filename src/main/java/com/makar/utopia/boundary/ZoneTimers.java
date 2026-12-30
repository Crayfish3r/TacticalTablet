package com.makar.utopia.boundary;

/** One excursion clock. Offline time never spends combat or earns sanctuary recovery. */
final class ZoneTimers {
    static final int COMBAT_MILLIS=90_000;
    private static final int RECOVERY=120_000;
    private CityZone zone=CityZone.OUTSIDE;
    private long updatedAt, combatUntil, safeSince=-1;
    private int spent;
    private boolean locked;

    ZoneTimers(long now) { updatedAt=now; }

    CityZone zone() { return zone; }
    int spent() { return spent; }
    boolean locked() { return locked; }
    int remaining() { return locked ? 0 : Math.max(0,zone.gracePeriod()-spent); }
    boolean protectedNow() { return zone.sanctuary() || remaining()>0; }
    int combatRemaining(long now) { return (int)Math.max(0,Math.min(COMBAT_MILLIS,combatUntil-now)); }
    long combatUntil() { return combatUntil; }
    boolean inCombat() { return combatRemaining(updatedAt)>0; }

    void resume(int elapsed,boolean exhausted,int combat,long now) {
        spent=Math.max(0,Math.min(elapsed,CityZone.TIMED_PROTECTION_MILLIS));
        combatUntil=now+Math.max(0,Math.min(combat,COMBAT_MILLIS));
        locked=exhausted || combat>0 || spent>=CityZone.TIMED_PROTECTION_MILLIS;
    }

    void tagCombat(long now) {
        combatUntil=now+COMBAT_MILLIS;
        locked=true;
        safeSince=-1;
    }
    void clearCombat() { combatUntil=0; }
    void interruptRecovery() { safeSince=-1; }

    void observe(long now,CityZone current) {
        // Charge the old zone first, including the last interval before crossing its edge.
        if (zone.gracePeriod()>0 && !locked) {
            spent=(int)Math.min(zone.gracePeriod(),spent+Math.max(0,now-updatedAt));
            if (spent>=zone.gracePeriod()) locked=true;
        }
        if (zone.sanctuary() && safeSince>=0 && now-safeSince>=RECOVERY) {
            spent=0;
            locked=false;
        }
        if (current.sanctuary()) {
            if (safeSince<0) safeSince=Math.max(now,combatUntil);
        } else {
            safeSince=-1;
            // RED, active events and departures from the city have no grace.
            if (spent>=current.gracePeriod() || combatRemaining(now)>0) locked=true;
        }
        zone=current;
        updatedAt=now;
    }
}
