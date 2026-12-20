package com.makar.utopia.shop;

import java.util.*;

/** Executable without Forge. Covers conservation, unique identity, persistence DTO boundaries. */
public final class SecondaryStage03Probe {
    private static long checks;
    private static void check(boolean ok,String message) { checks++; if (!ok) throw new AssertionError(message); }
    private static void reject(Runnable action) { try { action.run(); throw new AssertionError("Expected rejection"); } catch (IllegalArgumentException ex) { checks++; } }
    private static final String SKU="HILL/utopia:crowbar/", OTHER="MARKET/utopia:crowbar/";
    private static String id(long i) { return new UUID(0,i).toString(); }
    private static UsedStock.Lot lot(String sku,int n,boolean ready,int payload) {
        return new UsedStock.Lot(sku,n,Base64.getEncoder().encodeToString(new byte[]{1,2,(byte)payload}),123456L,ready);
    }
    public static void main(String[] args) {
        String plate="HILL/packengine:fracturepoint_ceramic_plate_level_iv/";
        for (int r=0;r<=1;r++) for (int free=0;free<=8;free++) for (int n=1;n<=64;n++) {
            var orders=new HashMap<String,Long>();
            if (r==1) PlateStock.recycle(orders,plate,1);
            var candidate=new HashMap<>(orders);
            int made=PlateStock.recycle(candidate,plate,n);
            int tail=PlateStock.remainder(candidate,plate);
            check(2*made+tail==n+r && tail<2,"plate conservation");
            check(PlateStock.remainder(orders,plate)==r,"candidate rollback");
            check(PlateStock.extra(n,r)==made+tail-r,"quote occupancy");
            check((n<=PlateStock.room(8-free,8,r))==(made+tail-r<=free),"plate capacity");
            PlateStock.validate(candidate);
        }
        reject(()->PlateStock.validate(Map.of("platePair/"+plate,2L)));
        reject(()->PlateStock.validate(Map.of("platePair/"+SKU,1L)));
        check(PlateStock.room(10,9,1)==0,"overfull stock");
        var lots=new HashMap<String,UsedStock.Lot>(); var pending=new HashMap<String,Integer>(); var shelf=new HashMap<String,Integer>();
        shelf.put(SKU,5); pending.put(SKU,2);
        var a=lot(SKU,2,false,12); check(UsedStock.add(lots,id(1),a),"accept");
        check(UsedStock.take(lots,id(1),SKU,2)==null,"cannot buy pending");
        UsedStock.validate(lots,shelf,pending);
        var previous=new HashMap<>(lots); var next=new HashMap<>(lots);
        UsedStock.release(next,SKU); shelf.put(SKU,7); pending.put(SKU,0);
        check(!previous.get(id(1)).ready() && next.get(id(1)).ready(),"isolated prepared generation");
        check(UsedStock.generic(7,next,SKU)==5,"no duplicated template stock");
        UsedStock.validate(next,shelf,pending);
        check(UsedStock.take(next,id(1),OTHER,2)==null,"wrong trader");
        check(UsedStock.take(next,id(1),SKU,1)==null,"wrong count");
        var received=UsedStock.take(next,id(1),SKU,2);
        check(received.nbt().equals(a.nbt()) && received.ready(),"exact payload delivered");
        check(UsedStock.take(next,id(1),SKU,2)==null,"cannot buy twice");
        shelf.put(SKU,5); UsedStock.validate(next,shelf,pending);
        reject(()->new UsedStock.Lot(SKU,65,"AA==",1,true));
        reject(()->new UsedStock.Lot(SKU,1,"not valid",1,true));
        reject(()->new UsedStock.Lot("EDIK/utopia:crowbar/",1,"AA==",1,true));
        reject(()->UsedStock.validate(Map.of(id(1),a),Map.of(),Map.of()));
        var bound=new HashMap<String,UsedStock.Lot>();
        for (int i=0;i<UsedStock.MAX_LOTS;i++) check(UsedStock.add(bound,id(i),lot(SKU,1,true,i)),"bounded lots");
        check(!UsedStock.add(bound,id(999),lot(SKU,1,true,1)),"capacity refusal");
        // Random interleavings with receipt release and transactions; total physical count must balance.
        var random=new Random(3054); lots.clear(); int ready=10,incoming=0,paid=0,sold=0,generated=10; long counter=0;
        for(int i=0;i<100_000;i++) {
            switch(random.nextInt(5)) {
                case 0 -> { int n=1+random.nextInt(6); if (UsedStock.add(lots,id(++counter),lot(SKU,n,false,i))) { incoming+=n; paid+=n; } }
                case 1 -> { UsedStock.release(lots,SKU); ready+=incoming; incoming=0; }
                case 2 -> { var candidate=lots.entrySet().stream().filter(e->e.getValue().ready()).findFirst().orElse(null);
                    if(candidate!=null){ var l=UsedStock.take(lots,candidate.getKey(),SKU,candidate.getValue().units()); ready-=l.units(); sold+=l.units(); } }
                case 3 -> { if(UsedStock.generic(ready,lots,SKU)>0){ready--; sold++;} }
                case 4 -> { ready++;generated++; }
            }
            UsedStock.validate(lots,Map.of(SKU,ready),Map.of(SKU,incoming));
            check(ready+incoming+sold==generated+paid,"physical conservation");
            check(UsedStock.generic(ready,lots,SKU)>=0,"generic balance");
        }
        // Used purchase spread: conservative cap with exact stock after the purchase and all bundle sizes.
        var rates=EconomyMath.DEFAULT;
        for(int normal=1;normal<=64;normal++) for(int total=1;total<=normal*4;total++) for(int units=1;units<=Math.min(64,total);units++) {
            long refund=0;
            for(int i=0;i<units;i++) {
                int stock=total-units+i;
                long ask=EconomyMath.ask(10000,stock+1,normal,12,rates);
                refund+=Math.min(EconomyMath.bid(5000,stock,normal,rates),EconomyMath.cap(ask,1,rates));
            }
            long floor=UsedStock.minimumPrice(refund,rates.spread());
            check(floor>refund,"positive spread");
        }
        System.out.println("SECONDARY_STAGE03_PROBE PASSED: "+checks+" checks");
    }
}
