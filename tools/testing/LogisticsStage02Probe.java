package com.makar.utopia.shop;

import java.util.*;

public final class LogisticsStage02Probe {
    private static int checks;
    private static void check(boolean ok,String context) {
        checks++;
        if (!ok) throw new AssertionError(context);
    }
    private static void reject(Runnable r) {
        try { r.run(); } catch (IllegalArgumentException|ArithmeticException expected) { checks++; return; }
        throw new AssertionError("Expected invalid ledger");
    }
    public static void main(String[] args) {
        String id="HILL/tacz:ammo/tacz:9mm", med="MEDICAL/moderndamage:sterile_gauze/";
        long now=1_800_000_000_000L;
        var state=new HashMap<String,Long>();
        LogisticsLedger.validate(state);
        state.put(LogisticsLedger.VERSION,1L);
        LogisticsLedger.next(state,"HILL",now+60000);
        LogisticsLedger.plan(state,id,30);
        LogisticsLedger.validate(state);
        var prepared=new HashMap<>(state);
        LogisticsLedger.accept(prepared,id,30,now,60000);
        check(LogisticsLedger.pending(state,id)==0,"uncommitted sale cannot leak");
        check(LogisticsLedger.pending(prepared,id)==30,"intake persisted");
        check(LogisticsLedger.owned(40,prepared,id)==70,"owned stock");
        check(LogisticsLedger.incomingRoom(40,prepared,id,75)==5,"reservation");
        check(LogisticsLedger.incomingRoom(40,prepared,id,50)==0,"lowered capacity never clips accepted goods");
        LogisticsLedger.accept(prepared,id,5,now+30000,60000);
        check(LogisticsLedger.due(prepared,id)==now+60000,"deadline is stable");
        LogisticsLedger.validate(prepared);
        var restarted=new HashMap<>(prepared);
        check(LogisticsLedger.release(restarted,id,now+59999).units()==0,"not early");
        var receipt=LogisticsLedger.release(restarted,id,now+60000);
        check(receipt.units()==35,"release all paid stock exactly once");
        check(LogisticsLedger.release(restarted,id,now+60001).units()==0,"no duplicate");
        check(LogisticsLedger.owned(75,restarted,id)==75,"conservation");
        check(LogisticsLedger.movement(restarted,id).reason()==LogisticsLedger.Reason.PLAYER_SUPPLY,"receipt reason");
        check(LogisticsLedger.movement(restarted,id).units()==35,"movement count");
        check(LogisticsLedger.planned(restarted,id)==30,"saved import not rerolled by intake");
        check(LogisticsLedger.minutes(now+60001,now)==2 && LogisticsLedger.minutes(now,now)==0,"eta");
        LogisticsLedger.clearPlan(restarted,"HILL");
        check(LogisticsLedger.planned(restarted,id)==0 && LogisticsLedger.pending(prepared,id)==35,"clear only plan");
        LogisticsLedger.validate(restarted);
        var invalid=new HashMap<>(prepared); invalid.remove("logistics/due/"+id);
        reject(()->LogisticsLedger.validate(invalid));
        invalid.clear(); invalid.put("logistics/version",2L); reject(()->LogisticsLedger.validate(invalid));
        invalid.clear(); invalid.put("logistics/pending/"+id,1L); reject(()->LogisticsLedger.validate(invalid));
        invalid.clear(); invalid.putAll(prepared); invalid.put("logistics/reason/"+id,999L); reject(()->LogisticsLedger.validate(invalid));
        invalid.clear(); invalid.putAll(prepared); invalid.put("logistics/unknown/"+id,1L); reject(()->LogisticsLedger.validate(invalid));
        var candidates=List.of(new LogisticsLedger.Candidate(med,0,32,6,true),
                new LogisticsLedger.Candidate(id,0,180,30,false),
                new LogisticsLedger.Candidate("HILL/utopia:hardtack/",5,10,1,false),
                new LogisticsLedger.Candidate("HILL/utopia:crowbar/",3,5,1,false),
                new LogisticsLedger.Candidate("HILL/utopia:vodka/",4,4,1,false));
        Set<Map<String,Integer>> manifests=new HashSet<>();
        Random random=new Random(31);
        for (int i=0;i<1000;i++) {
            var m=LogisticsLedger.manifest(candidates,3,1,3,random);
            manifests.add(m);
            check(m.size()==3 && m.containsKey(med),"guaranteed basic line and distinct SKUs");
            for (var c:candidates) if (m.containsKey(c.id()))
                check(m.get(c.id())>=c.pack() && m.get(c.id())<=c.normal(),"manifest quantity");
        }
        check(manifests.size()>20,"random composition and size");
        for (int stock=0;stock<=100;stock++) for (int pending=0;pending<=100;pending++) for (int order=0;order<=20;order++) {
            int n=LogisticsLedger.importUnits(order,stock+pending,80);
            check(n>=0 && n<=order && (n==0 || stock+pending+n<=80),"import cannot overfill target or steal receipt space");
        }
        // Random interleavings: paid accepted stock, purchases, and due release preserve all units.
        for (int trial=0;trial<100;trial++) {
            var m=new HashMap<String,Long>(); m.put(LogisticsLedger.VERSION,1L);
            int available=0,accepted=0,bought=0;
            long time=now;
            for (int step=0;step<500;step++) {
                time+=random.nextInt(60000);
                if (random.nextBoolean()) {
                    int n=Math.min(random.nextInt(64)+1,LogisticsLedger.incomingRoom(available,m,id,180));
                    if (n>0) { LogisticsLedger.accept(m,id,n,time,120000); accepted+=n; }
                } else {
                    int n=Math.min(available,random.nextInt(30)+1);
                    available-=n; bought+=n;
                }
                available+=LogisticsLedger.release(m,id,time).units();
                check(available+LogisticsLedger.pending(m,id)==accepted-bought,"stock conservation");
                LogisticsLedger.validate(m);
            }
        }
        System.out.println("LOGISTICS_STAGE02_PROBE PASSED checks="+checks);
    }
}
