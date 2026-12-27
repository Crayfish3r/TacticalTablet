package com.makar.utopia.shop;

import java.util.*;

/** Bounded, server-thread telemetry stored in the same orders map as the committed market.
 * No external writes, no player identity, no synthetic backfill. All amounts are whole cents. */
final class InfoStats {
    static final String PREFIX="info04/", SINCE=PREFIX+"since";
    static final long HOUR=3_600_000L, SAMPLE_PERIOD=2*HOUR;
    static final int SAMPLES=12, HOURS=24, MAX_QUOTES=256, MAX_KEY=200, MAX_HISTORY_CHARS=180_000, MAX_SKUS=256, MAX_SKU_CHARS=100_000;
    private static final long MAX=Long.MAX_VALUE-1;
    private static final Set<String> STATIONS=Set.of("HILL","MEDICAL","MARKET");
    private static final String SKU_COUNT=PREFIX+"sku_count";
    private static final Set<String> TRADE=Set.of("buys","sales","bought","sold","spent","earned");
    record Cash(long in,long out) {}
    record Trade(long buys,long sales,long bought,long sold,long spent,long earned) {}
    record Point(long at,long cents) {}
    private InfoStats() {}
    static boolean active(Map<String,Long> m) { return m.containsKey(SINCE); }
    static void initialize(Map<String,Long> m,long now) {
        if (now<=0) throw new IllegalArgumentException("Invalid telemetry clock");
        m.putIfAbsent(SINCE,now);
    }
    static long since(Map<String,Long> m) { return get(m,SINCE); }
    private static long get(Map<String,Long> m,String k) { return m.getOrDefault(k,0L); }
    static long sum(long a,long b) {
        if (a<0 || b<0) throw new IllegalArgumentException("Negative telemetry");
        return a>=MAX-b?MAX:a+b;
    }
    private static void add(Map<String,Long> m,String k,long v) {
        if (v>0) m.put(k,sum(get(m,k),v));
    }
    private static int slot(long time,long interval,int slots) { return (int)Math.floorMod(time/interval,slots); }
    private static String cashBucket(int s) { return PREFIX+"w/"+s+"/"; }
    private static String priceBucket(int s) { return PREFIX+"p/"+s+"/"; }
    static void cash(Map<String,Long> m,long before,long after,long now) {
        if (before<0 || after<0 || now<=0) throw new IllegalArgumentException("Invalid wallet observation");
        if (before==after) return;
        initialize(m,now);
        String direction=after>before?"in":"out";
        long delta=after>before?after-before:before-after;
        add(m,PREFIX+"cash/"+direction,delta);
        String bucket=cashBucket(slot(now,HOUR,HOURS));
        long hour=now/HOUR+1, previous=get(m,bucket+"at");
        // A backwards wall clock must not erase a newer bucket or inflate the recent window.
        if (previous>hour) return;
        if (previous!=hour) {
            m.remove(bucket+"in"); m.remove(bucket+"out"); m.put(bucket+"at",hour);
        }
        add(m,bucket+direction,delta);
    }
    private static final Set<String> FLOWS=Set.of("shop_buy","shop_sell","trophy","trainer","other_in","other_out");
    static void flow(Map<String,Long> m,String kind,long cents,long now) {
        if (!FLOWS.contains(kind) || cents<0) throw new IllegalArgumentException("Invalid cash flow");
        if (cents==0) return;
        initialize(m,now);
        add(m,PREFIX+"flow/"+kind,cents);
    }
    static String flows(Map<String,Long> m) {
        var result=new TreeMap<String,Long>();
        for (String kind:FLOWS) result.put(kind,get(m,PREFIX+"flow/"+kind));
        return result.toString();
    }
    static Cash cash(Map<String,Long> m) { return new Cash(get(m,PREFIX+"cash/in"),get(m,PREFIX+"cash/out")); }
    static Cash recent(Map<String,Long> m,long now) {
        long hour=now/HOUR+1,in=0,out=0;
        for (int s=0;s<HOURS;s++) {
            String b=cashBucket(s); long h=get(m,b+"at");
            if (h<=0 || h>hour || h<hour-HOURS+1) continue;
            in=sum(in,get(m,b+"in")); out=sum(out,get(m,b+"out"));
        }
        return new Cash(in,out);
    }
    static void trade(Map<String,Long> m,String station,int units,long cents,long now) {
        if (!STATIONS.contains(station) || units==0 || units==Integer.MIN_VALUE || cents<0)
            throw new IllegalArgumentException("Invalid trade observation");
        initialize(m,now);
        accumulate(m,PREFIX+"t/"+station+"/",units,cents);
    }
    static void trade(Map<String,Long> m,String station,String sku,int units,long cents,long now) {
        trade(m,station,units,cents,now);
        if (!skuValid(sku) || !sku.startsWith(station+"/")) return;
        String b=PREFIX+"s/"+sku+"#";
        if (!m.containsKey(b+"seen")) {
            long count=get(m,SKU_COUNT);
            if (count>=MAX_SKUS || skuChars(m)+7L*(b.length()+40)>MAX_SKU_CHARS) return; // Aggregate totals remain complete; only detail is bounded.
            m.put(b+"seen",1L); m.put(SKU_COUNT,count+1);
        }
        accumulate(m,b,units,cents);
    }
    private static long skuChars(Map<String,Long> m) {
        return m.keySet().stream().filter(k->k.startsWith(PREFIX+"s/") && k.endsWith("#seen"))
                .mapToLong(k->7L*(k.length()-4+40)).sum();
    }
    private static void accumulate(Map<String,Long> m,String b,int units,long cents) {
        if (units<0) { add(m,b+"buys",1); add(m,b+"bought",-(long)units); add(m,b+"spent",cents); }
        else { add(m,b+"sales",1); add(m,b+"sold",units); add(m,b+"earned",cents); }
    }
    static Trade trade(Map<String,Long> m,String station) {
        return readTrade(m,PREFIX+"t/"+station+"/");
    }
    private static Trade readTrade(Map<String,Long> m,String b) {
        return new Trade(get(m,b+"buys"),get(m,b+"sales"),get(m,b+"bought"),get(m,b+"sold"),get(m,b+"spent"),get(m,b+"earned"));
    }
    static Map<String,Trade> items(Map<String,Long> m,String station) {
        var result=new TreeMap<String,Trade>(); String prefix=PREFIX+"s/"+station+"/";
        for (String key:m.keySet()) if (key.startsWith(prefix) && key.endsWith("#seen")) {
            String base=key.substring(0,key.length()-4);
            result.put(key.substring((PREFIX+"s/").length(),key.length()-5),readTrade(m,base));
        }
        return Collections.unmodifiableMap(result);
    }
    static String quoteKey(String sku,int pack) { return sku+"#"+pack; }
    private static boolean skuValid(String s) {
        return s!=null && s.length()<=MAX_KEY-3 && s.matches("(?:HILL|MEDICAL|MARKET)/[a-z0-9_:.\\-/]+/[a-z0-9_:.\\-/]*");
    }
    private static boolean quoteKeyValid(String s) {
        int split=s.lastIndexOf('#');
        if (split<=0 || !skuValid(s.substring(0,split))) return false;
        String pack=s.substring(split+1);
        return pack.matches("[1-9][0-9]?") && Integer.parseInt(pack)<=64;
    }
    static boolean due(Map<String,Long> m,long now) {
        long at=get(m,priceBucket(slot(now,SAMPLE_PERIOD,SAMPLES))+"at");
        return at==0 || at/SAMPLE_PERIOD<now/SAMPLE_PERIOD;
    }
    static long nextSample(long now) { return (now/SAMPLE_PERIOD+1)*SAMPLE_PERIOD; }
    private static void removeBucket(Map<String,Long> m,int s) {
        String b=priceBucket(s); m.keySet().removeIf(k->k.startsWith(b));
    }
    private static long historyChars(Map<String,Long> m) {
        return m.keySet().stream().filter(k->k.startsWith(PREFIX+"p/")).mapToLong(k->k.length()+28L).sum();
    }
    /** At most one observation per two-hour UTC bucket; offline gaps remain gaps. */
    static boolean sample(Map<String,Long> m,long now,Map<String,Long> quotes) {
        if (now<=0 || !due(m,now)) return false;
        initialize(m,now);
        int s=slot(now,SAMPLE_PERIOD,SAMPLES); String b=priceBucket(s);
        for (int i=0;i<SAMPLES;i++) {
            long at=get(m,priceBucket(i)+"at");
            if (at>0 && at/SAMPLE_PERIOD<now/SAMPLE_PERIOD-SAMPLES+1) removeBucket(m,i);
        }
        removeBucket(m,s);
        m.put(b+"at",now);
        int count=0;
        for (var entry:new TreeMap<>(quotes).entrySet()) {
            if (count>=MAX_QUOTES) break;
            if (!quoteKeyValid(entry.getKey()) || entry.getValue()==null || entry.getValue()<=0 || entry.getValue()>=Long.MAX_VALUE) continue;
            m.put(b+"q/"+entry.getKey(),entry.getValue()); count++;
        }
        // Keep the newest observations within a fixed storage budget even for large optional catalogs.
        while (historyChars(m)>MAX_HISTORY_CHARS) {
            int oldest=-1; long at=Long.MAX_VALUE;
            for (int i=0;i<SAMPLES;i++) {
                long candidate=get(m,priceBucket(i)+"at");
                if (i!=s && candidate>0 && candidate<at) { oldest=i; at=candidate; }
            }
            if (oldest<0) throw new IllegalStateException("Single price sample exceeds budget");
            removeBucket(m,oldest);
        }
        return true;
    }
    static List<Point> history(Map<String,Long> m,String quote,long now) {
        var result=new ArrayList<Point>(); long bucket=now/SAMPLE_PERIOD;
        for (int i=0;i<SAMPLES;i++) {
            String b=priceBucket(i); long at=get(m,b+"at"), price=get(m,b+"q/"+quote);
            if (at>0 && at<=now && at/SAMPLE_PERIOD>=bucket-SAMPLES+1 && price>0) result.add(new Point(at,price));
        }
        result.sort(Comparator.comparingLong(Point::at)); return List.copyOf(result);
    }
    static void validate(Map<String,Long> m) {
        if (!active(m)) {
            if (m.keySet().stream().anyMatch(k->k.startsWith(PREFIX))) throw new IllegalArgumentException("Unversioned telemetry");
            return;
        }
        if (since(m)<=0 || since(m)>=Long.MAX_VALUE-HOUR) throw new IllegalArgumentException("Invalid telemetry epoch");
        int[] counts=new int[SAMPLES]; int fields=0,skus=0;
        for (var entry:m.entrySet()) {
            String k=entry.getKey(); if (!k.startsWith(PREFIX)) continue;
            Long v=entry.getValue();
            if (++fields>MAX_QUOTES*SAMPLES+MAX_SKUS*7+200 || v==null || v<=0 || v>=Long.MAX_VALUE) throw new IllegalArgumentException("Invalid telemetry value");
            if (k.equals(SINCE) || k.equals(PREFIX+"cash/in") || k.equals(PREFIX+"cash/out")) continue;
            if (k.startsWith(PREFIX+"flow/") && FLOWS.contains(k.substring((PREFIX+"flow/").length()))) continue;
            if (k.equals(SKU_COUNT)) { if (v>MAX_SKUS) throw new IllegalArgumentException("Too many telemetry SKUs"); continue; }
            if (k.startsWith(PREFIX+"s/")) {
                int sep=k.lastIndexOf('#');
                if (sep<= (PREFIX+"s/").length() || !skuValid(k.substring((PREFIX+"s/").length(),sep)))
                    throw new IllegalArgumentException("Invalid trade SKU");
                String metric=k.substring(sep+1); String marker=k.substring(0,sep+1)+"seen";
                if (get(m,marker)!=1) throw new IllegalArgumentException("Missing SKU marker");
                if (metric.equals("seen")) { if (++skus>MAX_SKUS) throw new IllegalArgumentException("Too many SKUs"); }
                else if (!TRADE.contains(metric)) throw new IllegalArgumentException("Invalid SKU metric");
                continue;
            }
            String[] p=k.substring(PREFIX.length()).split("/",4);
            if (p.length<3) throw new IllegalArgumentException("Invalid telemetry key");
            if (p[0].equals("t") && p.length==3 && STATIONS.contains(p[1]) && TRADE.contains(p[2])) continue;
            if (!p[0].equals("p") && !p[0].equals("w")) throw new IllegalArgumentException("Unknown telemetry key");
            int i=Integer.parseInt(p[1]); boolean prices=p[0].equals("p");
            if (!Integer.toString(i).equals(p[1]) || i<0 || i>=(prices?SAMPLES:HOURS)) throw new IllegalArgumentException("Invalid bucket");
            String b=prices?priceBucket(i):cashBucket(i); long at=get(m,b+"at");
            if (prices) {
                if (at<=0 || at>=Long.MAX_VALUE-SAMPLE_PERIOD || slot(at,SAMPLE_PERIOD,SAMPLES)!=i) throw new IllegalArgumentException("Invalid sample time");
                if (p.length==3 && p[2].equals("at")) continue;
                if (p.length==4 && p[2].equals("q") && quoteKeyValid(p[3]) && ++counts[i]<=MAX_QUOTES) continue;
            } else {
                if (at<=0 || at>Long.MAX_VALUE/HOUR || Math.floorMod(at-1,HOURS)!=i) throw new IllegalArgumentException("Invalid cash bucket");
                if (p.length==3 && Set.of("at","in","out").contains(p[2])) continue;
            }
            throw new IllegalArgumentException("Invalid telemetry key: "+k);
        }
        if (skus!=get(m,SKU_COUNT) || skuChars(m)>MAX_SKU_CHARS) throw new IllegalArgumentException("SKU counter mismatch");
        if (historyChars(m)>MAX_HISTORY_CHARS) throw new IllegalArgumentException("Telemetry history exceeds limit");
    }
}
