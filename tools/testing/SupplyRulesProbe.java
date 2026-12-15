package com.makar.utopia.survival;

import java.util.UUID;
import static com.makar.utopia.survival.SupplyRules.*;
import static com.makar.utopia.survival.SupplyRules.Alcohol.*;

public final class SupplyRulesProbe {
    private static void check(boolean value,String name) {
        if (!value) throw new AssertionError(name);
    }

    public static void main(String[] args) {
        var first=drink(VODKA,new long[0],0);
        check(!first.poison() && !first.fatal() && first.nauseaSeconds()==0,"first dose");
        var second=drink(VODKA,first.times(),10_000);
        check(second.nauseaSeconds()==15 && !second.poison(),"second dose");
        var third=drink(VODKA,second.times(),20_000);
        check(third.poison() && !third.fatal(),"third dose");
        check(drink(VODKA,third.times(),89_999).fatal(),"fourth in 90s");
        var boundary=drink(VODKA,third.times(),90_000);
        check(!boundary.fatal() && boundary.poison(),"exactly 90s");
        check(drink(VODKA,boundary.times(),91_000).fatal(),"sliding window");
        check(drink(VODKA,third.times(),620_000).times().length==1,"ten minute reset");
        check(drink(VODKA,third.times(),600_000).times().length==3,"expire oldest only");
        check(drink(BEER,second.times(),20_000).nauseaSeconds()==10,"third beer");
        check(!drink(WHISKEY,second.times(),20_000).poison(),"third whiskey");
        long[] history=third.times();
        for (int i=0;i<100;i++) {
            var dose=drink(WHISKEY,history,21_000+i);
            check(!dose.fatal() && dose.poison() && dose.times().length==4,"whiskey");
            history=dose.times();
        }
        int[] weights=new int[Bonus.values().length];
        for (int i=0;i<100;i++) weights[food(i).ordinal()]++;
        for (var b:Bonus.values()) check(weights[b.ordinal()]==(b==Bonus.BEER?40:12),"pool "+b);
        int[] rates={4,12,25,60};
        for (var source:Source.values()) {
            int hits=0;
            for (int i=0;i<100;i++) if (source.awards(i)) hits++;
            check(hits==rates[source.ordinal()],"drop chance "+source);
        }
        UUID player=new UUID(41L,38L);
        int hits=0;
        for (int day=1;day<=10000;day++) {
            var food=quest(player,"delivery_hill",day);
            check(food==quest(player,"delivery_hill",day),"reroll");
            if (food!=null) hits++;
        }
        check(hits>5700 && hits<6300,"quest distribution");
        System.out.println("SUPPLY_RULES_PROBE PASSED");
    }
}
