package com.makar.utopia.shop;

import static com.makar.utopia.shop.BodyanRules.*;

public final class BodyanRulesProbe {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }
    private static void tier(int seen,int total,int dollars,int reputation,boolean gift) {
        var result=report(seen,total);
        check(result.dollars()==dollars && result.reputation()==reputation && result.gift()==gift);
    }
    public static void main(String[] args) {
        tier(1,2,0,-10,false);
        tier(59,100,0,-10,false);
        tier(3,5,15,0,false);
        tier(79,100,15,0,false);
        tier(4,5,35,10,false);
        tier(9,10,35,10,false);
        tier(99,100,35,10,false);
        tier(1,1,50,20,true);
        try { report(0,5); throw new AssertionError(); } catch (IllegalArgumentException expected) {}
        check(port(111,164) && port(129,264) && !port(110,164) && !port(129,265));
        check(BARRELS.size()==8 && BARRELS.stream().distinct().count()==8);
        for (var b:BARRELS) check(QUIET_AREA.contains(b.x(),b.z()));
        check(QUIET_AREA.contains(15,-339) && QUIET_AREA.contains(70,-305));
        check(!QUIET_AREA.contains(15,-305) && !QUIET_AREA.contains(70,-339));
        check(!due(0,100) && !due(100+DELAY,300099) && due(100+DELAY,300100));
        System.out.println("BODYAN_RULES_PROBE PASSED");
    }
}
