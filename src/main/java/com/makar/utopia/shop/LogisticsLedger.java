package com.makar.utopia.shop;

import java.util.Map;
import java.util.Set;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.random.RandomGenerator;

/** Bounded per-SKU metadata in Market.Ledger.orders. No world objects or I/O.
 * A player sale and its receipt live in the very same prepared market generation. */
final class LogisticsLedger {
    static final String VERSION="logistics/version";
    private static final String PREFIX="logistics/";
    private static final Set<String> STATIONS=Set.of("HILL","MEDICAL","MARKET");
    static final int LIMIT=1_000_000;
    enum Reason {
        NONE, MIGRATION, PURCHASE, INTAKE, PLAYER_SUPPLY, IMPORT, CONTRACT, CRATES, INCIDENT_LOSS, MISSED, EVENT, ONBOARDING;
        int sign() { return this==PURCHASE || this==INCIDENT_LOSS || this==MISSED?-1:1; }
    }
    record Movement(Reason reason,int units,long time) {}
    record Receipt(int units,long due) {}
    record Candidate(String id,int stock,int normal,int pack,boolean essential,boolean uncommon) {
        Candidate(String id,int stock,int normal,int pack,boolean essential) {
            this(id,stock,normal,pack,essential,false);
        }
        Candidate {
            if (stock<0 || normal<=0 || pack<=0 || pack>normal) throw new IllegalArgumentException("Invalid candidate");
        }
        int weight() { return 1+(int)((uncommon?50L:100L)*Math.max(0,normal-stock)/normal); }
    }
    /** Select without replacement. Essential lines are guaranteed; other lines weighted by shortage.
     * Even full shelves may have a future order, since stock can be sold before the scheduled arrival. */
    static Map<String,Integer> manifest(List<Candidate> candidates,int lines,int minPacks,int maxPacks,RandomGenerator random) {
        if (lines<1 || minPacks<1 || maxPacks<minPacks || maxPacks>16) throw new IllegalArgumentException("Invalid route");
        var result=new LinkedHashMap<String,Integer>();
        var pool=new ArrayList<Candidate>();
        for (var c:candidates) {
            if (c.essential()) result.put(c.id(),Math.min(c.normal(),c.pack()*random.nextInt(minPacks,maxPacks+1)));
            else pool.add(c);
        }
        while (result.size()<lines && !pool.isEmpty()) {
            int weight=pool.stream().mapToInt(Candidate::weight).sum();
            int pick=random.nextInt(weight), index=0;
            while (pick>=pool.get(index).weight()) pick-=pool.get(index++).weight();
            var c=pool.remove(index);
            result.put(c.id(),Math.min(c.normal(),c.pack()*random.nextInt(minPacks,maxPacks+1)));
        }
        return result;
    }
    static int importUnits(int requested,int owned,int normal) {
        if (requested<0 || owned<0 || normal<=0) throw new IllegalArgumentException("Invalid delivery");
        return Math.min(requested,Math.max(0,normal-owned));
    }
    private LogisticsLedger() {}
    static boolean active(Map<String,Long> m) { return m.getOrDefault(VERSION,0L)==1L; }
    private static String key(String type,String id) { return PREFIX+type+"/"+id; }
    private static long get(Map<String,Long> m,String type,String id) { return m.getOrDefault(key(type,id),0L); }
    private static void set(Map<String,Long> m,String type,String id,long value) {
        if (value==0) m.remove(key(type,id)); else m.put(key(type,id),value);
    }
    static int pending(Map<String,Long> m,String id) { return Math.toIntExact(get(m,"pending",id)); }
    static long due(Map<String,Long> m,String id) { return get(m,"due",id); }
    static int planned(Map<String,Long> m,String id) { return Math.toIntExact(get(m,"import",id)); }
    static void plan(Map<String,Long> m,String id,int units) { set(m,"import",id,units); }
    static long next(Map<String,Long> m,String station) { return get(m,"next",station); }
    static void next(Map<String,Long> m,String station,long due) { set(m,"next",station,due); }
    static void clearPlan(Map<String,Long> m,String station) {
        String p=key("import",station+"/");
        m.keySet().removeIf(k->k.startsWith(p));
    }

    static boolean retire(Map<String,Long> orders,String sku) {
        boolean changed=false;
        for (String field:List.of("pending","due","import","reason","units","time"))
            changed|=orders.remove(key(field,sku))!=null;
        return changed;
    }
    static void resetStock(Map<String,Long> orders,String station) {
        if (!STATIONS.contains(station)) throw new IllegalArgumentException("Invalid route");
        orders.remove(station);
        orders.remove(station+"Time");
        orders.remove(key("next",station));
        for (String field:List.of("pending","due","import","reason","units","time")) {
            String prefix=key(field,station+"/");
            orders.keySet().removeIf(k->k.startsWith(prefix));
        }
    }

    static int owned(int available,Map<String,Long> m,String id) { return Math.addExact(available,pending(m,id)); }
    static int incomingRoom(int available,Map<String,Long> m,String id,int capacity) {
        return Math.max(0,capacity-owned(available,m,id));
    }
    /** Later sales join the existing acceptance window; the first receipt fixes its deadline. */
    static void accept(Map<String,Long> m,String id,int units,long now,long delay) {
        if (units<=0 || delay<=0) throw new IllegalArgumentException("Invalid receipt");
        int total=Math.addExact(pending(m,id),units);
        if (total>LIMIT) throw new IllegalArgumentException("Receipt too large");
        if (pending(m,id)==0) set(m,"due",id,Math.addExact(now,delay));
        set(m,"pending",id,total);
        moved(m,id,Reason.INTAKE,units,now);
    }
    /** Replace a subset of a paid receipt without reopening its acceptance window. */
    static void reducePending(Map<String,Long> m,String id,int units) {
        int left=pending(m,id)-units;
        if (units<0 || left<0) throw new IllegalArgumentException("Invalid intake reduction");
        set(m,"pending",id,left);
        if (left==0) set(m,"due",id,0);
    }
    static Receipt release(Map<String,Long> m,String id,long now) {
        int n=pending(m,id); long due=due(m,id);
        if (n==0 || now<due) return new Receipt(0,0);
        set(m,"pending",id,0); set(m,"due",id,0);
        moved(m,id,Reason.PLAYER_SUPPLY,n,now);
        return new Receipt(n,due);
    }
    static void moved(Map<String,Long> m,String id,Reason reason,int units,long now) {
        if (units<=0) return;
        if (reason==Reason.NONE || now<=0 || units>LIMIT) throw new IllegalArgumentException("Invalid movement");
        set(m,"reason",id,reason.ordinal()); set(m,"units",id,units); set(m,"time",id,now);
    }
    static Movement movement(Map<String,Long> m,String id) {
        return new Movement(Reason.values()[Math.toIntExact(get(m,"reason",id))],Math.toIntExact(get(m,"units",id)),get(m,"time",id));
    }
    static int minutes(long due,long now) {
        if (due<=0) return 0;
        long delta=Math.max(0,due-now);
        return (int)Math.min(525600L,delta/60000+(delta%60000==0?0:1));
    }
    /** Old records may have unavailable modded SKUs. Keep their paid receipts untouched. */
    static void validate(Map<String,Long> m) {
        if (!m.containsKey(VERSION)) {
            if (m.keySet().stream().anyMatch(k->k.startsWith(PREFIX))) throw new IllegalArgumentException("Unversioned logistics metadata");
            return;
        }
        if (!active(m)) throw new IllegalArgumentException("Unsupported logistics version");
        int count=0;
        for (var entry:m.entrySet()) {
            String k=entry.getKey(); long v=entry.getValue();
            if (!k.startsWith(PREFIX) || k.equals(VERSION)) continue;
            if (++count>16000 || v<=0 || v>Long.MAX_VALUE-86400000L) throw new IllegalArgumentException("Invalid logistics field: "+k);
            String[] p=k.split("/",3);
            if (p.length!=3) throw new IllegalArgumentException("Invalid logistics key: "+k);
            String id=p[2];
            if (p[1].equals("next")) {
                if (!STATIONS.contains(id)) throw new IllegalArgumentException("Invalid station: "+k);
                continue;
            }
            // ResourceLocation paths may include slash. Stock keys use the same representation as MarketStore.
            if (STATIONS.stream().noneMatch(s->id.startsWith(s+"/")) || id.length()>512 || !id.matches("[A-Z]+/[a-z0-9_:.\\-/]+/[a-z0-9_:.\\-/]*"))
                throw new IllegalArgumentException("Invalid logistics SKU: "+k);
            switch (p[1]) {
                case "pending","due" -> {
                    if (pending(m,id)<=0 || pending(m,id)>LIMIT || due(m,id)<=0) throw new IllegalArgumentException("Invalid receipt: "+id);
                }
                case "import" -> { if (v>LIMIT || next(m,id.substring(0,id.indexOf('/')))<=0) throw new IllegalArgumentException("Invalid import: "+id); }
                case "reason","units","time" -> {
                    long r=get(m,"reason",id), n=get(m,"units",id), time=get(m,"time",id);
                    if (r<=0 || r>=Reason.values().length || n<=0 || n>LIMIT || time<=0) throw new IllegalArgumentException("Invalid movement: "+id);
                }
                default -> throw new IllegalArgumentException("Unknown logistics field: "+k);
            }
        }
    }
}
