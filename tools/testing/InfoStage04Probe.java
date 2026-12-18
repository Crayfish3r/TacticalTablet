package com.makar.utopia.shop;

import java.util.*;

/** Standalone JDK 17 regression checks; no game classes or registries. */
public final class InfoStage04Probe {
    private static int checks;
    private static void check(boolean ok,String name) { checks++; if (!ok) throw new AssertionError(name); }
    private static void reject(Map<String,Long> m,String name) {
        boolean rejected=false; try { InfoStats.validate(m); } catch (IllegalArgumentException ex) { rejected=true; }
        check(rejected,name);
    }
    public static void main(String[] args) {
        long start=1_800_000_000_000L, period=InfoStats.SAMPLE_PERIOD;
        start-=start%period;
        String sku="HILL/tacz:ammo/tacz:9mm", key=InfoStats.quoteKey(sku,30), other=InfoStats.quoteKey(sku,60);
        var m=new HashMap<String,Long>(); InfoStats.validate(m);
        InfoStats.initialize(m,start); InfoStats.initialize(m,start+1);
        check(InfoStats.since(m)==start,"idempotent epoch");
        check(InfoStats.sample(m,start,Map.of(key,900L,other,1800L)),"first observation");
        check(!InfoStats.sample(m,start+1000,Map.of(key,999L)),"same bucket must not rewrite history");
        check(InfoStats.history(m,key,start+1000).equals(List.of(new InfoStats.Point(start,900))),"original observation");
        check(InfoStats.history(m,other,start+1000).get(0).cents()==1800,"bundle key separation");
        check(InfoStats.sample(m,start+3*period,Map.of(key,1000L)),"after offline gap");
        check(InfoStats.history(m,key,start+3*period).size()==2,"no invented offline history");
        check(InfoStats.history(m,other,start+3*period).size()==1,"missing SKU not zero price");
        check(InfoStats.sample(m,start+12*period,Map.of(key,1200L)),"ring wraps");
        check(InfoStats.history(m,key,start+12*period).size()==2,"old sample expires");
        check(InfoStats.history(m,key,start+12*period).get(0).at()==start+3*period,"correct retention");
        InfoStats.validate(m);
        var next=new HashMap<>(m); InfoStats.cash(next,1000,1750,start+period);
        InfoStats.trade(next,"HILL",5,750,start+period);
        check(InfoStats.cash(m).in()==0 && InfoStats.trade(m,"HILL").sales()==0,"uncommitted candidate isolated");
        check(InfoStats.cash(next).in()==750 && InfoStats.trade(next,"HILL").earned()==750,"committed candidate values");
        check(InfoStats.recent(next,start+25*InfoStats.HOUR).in()==750,"hour window boundary");
        check(InfoStats.recent(next,start+26*InfoStats.HOUR).in()==0,"hour expiry");
        check(InfoStats.sum(Long.MAX_VALUE-2,100)==Long.MAX_VALUE-1,"counter saturation");
        InfoStats.validate(next);
        var invalid=new HashMap<>(next);invalid.remove(InfoStats.SINCE);reject(invalid,"missing epoch");
        invalid=new HashMap<>(next);invalid.put("info04/unknown",1L);reject(invalid,"unknown key");
        invalid=new HashMap<>(next);invalid.put("info04/p/99/at",start);reject(invalid,"bad bucket");
        invalid=new HashMap<>(next);invalid.put("info04/cash/in",-1L);reject(invalid,"negative value");
        invalid=new HashMap<>(next);invalid.put("info04/p/0/q/"+key,900L);invalid.remove("info04/p/0/at");reject(invalid,"orphan sample");
        var random=new Random(404); var state=new HashMap<String,Long>();
        var expected=new long[3][6]; var stations=List.of("HILL","MEDICAL","MARKET");
        var hours=new HashMap<Long,long[]>(); long totalIn=0,totalOut=0,balance=1000000,now=start;
        for (int i=0;i<20000;i++) {
            now+=random.nextInt(240000); long delta=random.nextInt(10001)-5000;
            if (balance+delta<0) delta=-balance;
            long after=balance+delta;
            var candidate=new HashMap<>(state); InfoStats.cash(candidate,balance,after,now);
            int station=random.nextInt(3),units=1+random.nextInt(64); long cents=Math.abs(delta);
            if (delta<0) units=-units;
            InfoStats.trade(candidate,stations.get(station),stations.get(station)+"/utopia:test/",units,cents,now);
            if (i%7==0) { check(InfoStats.cash(state).in()==totalIn,"rejected trade does not count"); continue; }
            state=candidate; balance=after;
            long[] hour=hours.computeIfAbsent(now/InfoStats.HOUR,k->new long[2]);
            if (delta>0) { totalIn+=delta;hour[0]+=delta; }
            else { totalOut-=delta;hour[1]-=delta; }
            long[] a=expected[station];
            if (units<0) { a[0]++;a[2]-=units;a[4]+=cents; } else { a[1]++;a[3]+=units;a[5]+=cents; }
            check(InfoStats.cash(state).equals(new InfoStats.Cash(totalIn,totalOut)),"lifetime cash");
            var t=InfoStats.trade(state,stations.get(station));
            check(t.equals(new InfoStats.Trade(a[0],a[1],a[2],a[3],a[4],a[5])),"station trade totals");
            check(InfoStats.items(state,stations.get(station)).get(stations.get(station)+"/utopia:test/").equals(t),"SKU trade totals");
            long ri=0,ro=0;
            for (int j=0;j<24;j++) { var v=hours.get(now/InfoStats.HOUR-j);if(v!=null){ri+=v[0];ro+=v[1];} }
            check(InfoStats.recent(state,now).equals(new InfoStats.Cash(ri,ro)),"rolling hour totals");
            if (i%37==0) InfoStats.validate(state);
        }
        InfoStats.validate(state);
        // Regressing the clock cannot erase a newer bucket or count it in the past.
        var backwards=new HashMap<String,Long>();
        InfoStats.cash(backwards,0,100,start+48*InfoStats.HOUR);
        InfoStats.cash(backwards,0,50,start+24*InfoStats.HOUR);
        check(InfoStats.cash(backwards).in()==150,"lifetime records clock regression");
        check(InfoStats.recent(backwards,start+48*InfoStats.HOUR).in()==100,"newer hour protected");
        check(InfoStats.recent(backwards,start+24*InfoStats.HOUR).in()==0,"future hour excluded");
        // Stress the fixed history budget with long, unique SKUs.
        var large=new HashMap<String,Long>(); var quotes=new HashMap<String,Long>();
        for (int i=0;i<256;i++) quotes.put("MARKET/mod:"+"a".repeat(150)+i+"/#1",100L+i);
        for (int i=0;i<36;i++) {
            check(InfoStats.sample(large,start+i*period,quotes),"large sample"); InfoStats.validate(large);
            check(InfoStats.history(large,quotes.keySet().iterator().next(),start+i*period).size()<=12,"bounded history");
        }
        check(InfoStats.history(large,quotes.keySet().iterator().next(),start+35*period).stream().mapToLong(InfoStats.Point::at).max().orElse(0)==start+35*period,"keeps latest sample");
        var bounded=new HashMap<String,Long>();
        for (int i=0;i<500;i++) InfoStats.trade(bounded,"HILL","HILL/mod:"+"x".repeat(150)+i+"/",1,100,start);
        InfoStats.validate(bounded);
        check(InfoStats.trade(bounded,"HILL").sold()==500,"SKU budget never loses aggregate turnover");
        check(InfoStats.items(bounded,"HILL").size()<=256,"SKU budget bounds detail");
        System.out.println("INFO_STAGE_04_PROBE PASSED: "+checks+" checks");
    }
}
