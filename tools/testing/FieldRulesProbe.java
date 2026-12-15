package com.makar.utopia.shop;

import java.util.*;
import static com.makar.utopia.shop.FieldRules.*;

public class FieldRulesProbe {
    static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    public static void main(String[] args) {
        var random=new Random(42);
        var routes=new HashSet<Route>();
        for (int i=0;i<500;i++) {
            var route=route(random);
            check(route.start()>=0 && route.start()<3 && route.cache()>=0 && route.cache()<3);
            routes.add(route);
        }
        check(routes.size()==9);
        check(STARTS.equals(List.of(new Site(68,113,-129),new Site(157,116,-69),new Site(-126,113,57))));
        check(CACHES.equals(List.of(new Site(-171,63,196),new Site(-314,64,-452),new Site(-172,63,-270))));
        var roofs=new HashSet<Site>();
        var deliveries=new HashSet<Integer>();
        for (long event=480000;event<481000;event++) {
            var roof=roof(event);
            check(roof.equals(roof(event)) && cargo(event)==cargo(event));
            check(listens(event,roof.x()+4,roof.y()+1,roof.z()));
            check(!listens(0,roof.x(),roof.y(),roof.z()));
            check(!roof.covers(roof.x()+4,roof.y(),roof.z()+1));
            check(!roof.covers(roof.x(),roof.y()-8,roof.z()));
            roofs.add(roof);
            deliveries.add(cargo(event));
        }
        check(roofs.size()==3 && deliveries.size()==8);
        check(canCarry(0) && canCarry(2) && !canCarry(3) && !canCarry(-1));
        check(payout(0)==0 && payout(3)==2400 && payout(4)==0);
        long mask=0;
        for (int i=0;i<64;i++) {
            check(available(mask,i));
            mask|=1L<<i;
            check(!available(mask,i));
        }
        check(!available(0,-1) && !available(0,64));
        System.out.println("FIELD_RULES_PROBE PASSED");
    }
}
