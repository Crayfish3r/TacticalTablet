package com.makar.utopia.shop;

import java.util.List;
import java.util.Random;

/** Personal frequencies use per-contract draws. The broadcast is shared by event ID. */
final class FieldRules {
    record Site(int x,int y,int z) {
        boolean covers(int px,int py,int pz) {
            double dx=(double)px-x,dz=(double)pz-z;
            return Math.abs(py-y)<=1 && dx*dx+dz*dz<=16;
        }
    }
    static final List<Site> STARTS=List.of(new Site(68,113,-129),new Site(157,116,-69),new Site(-126,113,57));
    static final List<Site> CACHES=List.of(new Site(-171,63,196),new Site(-314,64,-452),new Site(-172,63,-270));
    static final List<Site> ROOFS=List.of(new Site(-6,109,-212),new Site(-7,109,-339),new Site(92,92,-301));
    static final List<Site> CARGO=List.of(new Site(167,92,-199),new Site(160,91,-138),
            new Site(102,14,30),new Site(219,71,122),new Site(-127,113,54),
            new Site(-78,62,-24),new Site(-379,63,-116),new Site(-305,64,-340));
    record Route(int start,int cache) {}
    static Route route(java.util.random.RandomGenerator random) {
        return new Route(random.nextInt(STARTS.size()),random.nextInt(CACHES.size()));
    }
    static Site roof(long air) { return ROOFS.get(new Random(air*7919L).nextInt(ROOFS.size())); }
    static boolean listens(long air,int x,int y,int z) { return air>0 && roof(air).covers(x,y,z); }
    static int cargo(long air) { return new Random(air*104729L).nextInt(CARGO.size()); }

    static boolean available(long mask,int slot) { return slot>=0 && slot<64 && (mask&(1L<<slot))==0; }
    static boolean canCarry(int n) { return n>=0 && n<3; }
    static long payout(int loads) { return loads>=1 && loads<=3?loads*800L:0L; }
    private FieldRules() {}
}
