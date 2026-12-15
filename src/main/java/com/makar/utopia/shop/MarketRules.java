package com.makar.utopia.shop;

import java.util.Set;

final class MarketRules {
    static final long PERIOD=1_800_000L;
    static final Set<String> RARE=Set.of("cz75","tec_9","taurus943","glock_17","m1866","ak47","m700","22wmr",
            "762x39","30_06","scope_reap_ir","scope_standard_8x","scope_mk5hd","mrad");
    static final Set<String> MEDICAL=Set.of("israeli_bandage","nar_mfak_kit","pfizer_ibuprofen","cast_tape","skin_stapler","meclizine");
    record Policy(int normal,int pack,int orders) {
        int initial() { return orders>1 ? 0 : normal; }
    }
    record Stock(int count,long tick) {}
    static Policy policy(String owner,String name,int unit) {
        if (RARE.contains(name)) return new Policy(unit*2,unit,owner.equals("MARKET")?4:2);
        if (MEDICAL.contains(name)) return new Policy(unit*3,unit,1);
        return new Policy(unit*8,unit,0);
    }
    static int available(Policy p,Stock stock,long tick) {
        long elapsed=Math.min(10000,Math.max(0,tick-stock.tick));
        int n=stock.count;
        if (p.orders>0) return Math.max(0,n-(int)elapsed*p.pack);
        int delta=(int)elapsed*p.pack;
        return n>p.normal ? Math.max(p.normal,n-delta) : Math.min(p.normal,n+delta);
    }
    static long ask(long base,int count,int normal,int reputation) {
        int rate=100+Math.max(-8,Math.min(34,(normal-count)*34/normal));
        return Math.max(ContractBook.price(base,1000),ContractBook.price((base*rate+50)/100,reputation));
    }
    static long bid(long base,int count,int normal) {
        int rate=100-Math.max(0,Math.min(65,(count-normal)*35/normal));
        return Math.max(1,base*rate/100);
    }
    static boolean unlock(long total,Policy policy) {
        return policy.orders()<=1 || total>0 && total%policy.orders()==0;
    }
    static int adjust(int current,int units,Policy rule) {
        long n=(long)current+units;
        return n<0?-1:(int)Math.min(n,rule.normal()*4L);
    }
    private MarketRules() {}
}
