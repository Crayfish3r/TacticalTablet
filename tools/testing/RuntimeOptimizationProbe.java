package com.makar.utopia.shop;

import java.util.*;

/** Deterministic reference comparison. No Forge classes, disk writes or timing assertions. */
public final class RuntimeOptimizationProbe {
    private static long checks;
    private static final String[] STATIONS={"HILL","MEDICAL","MARKET"};
    private static final Random RANDOM=new Random(0x505056L);
    private static void check(boolean ok,String message) {
        checks++;
        if (!ok) throw new AssertionError(message);
    }
    private static void expectFailure(Runnable action) {
        boolean rejected=false;
        try { action.run(); } catch (IllegalStateException|UnsupportedOperationException ex) { rejected=true; }
        check(rejected,"expected rejection");
    }
    private static String sku(int n) { return STATIONS[n%3]+"/test:item_"+n+"/"; }
    private static UsedStock.Lot lot(int n,int count,boolean ready) {
        return new UsedStock.Lot(sku(n),count,"AQID",1+n,ready);
    }
    private static Map<String,UsedStock.Lot> lots(int size) {
        Map<String,UsedStock.Lot> result=new LinkedHashMap<>();
        for (int i=0;i<size;i++) result.put(new UUID(0,i+1).toString(),lot(RANDOM.nextInt(108),1+RANDOM.nextInt(64),RANDOM.nextBoolean()));
        return result;
    }
    private static void compare(Map<String,UsedStock.Lot> lots) {
        var index=new ShopReadIndex(lots);
        for (int n=0;n<110;n++) {
            String key=sku(n);
            int ready=UsedStock.units(lots,key,true);
            int shelf=ready+RANDOM.nextInt(1_000_001-ready);
            check(index.generic(shelf,key)==UsedStock.generic(shelf,lots,key),"generic mismatch");
            check(index.generic(ready,key)==0,"used stock must be subset");
            if (ready>0) expectFailure(()->index.generic(ready-1,key));
        }
        for (String station:STATIONS) {
            var old=lots.entrySet().stream().filter(e->e.getValue().ready() && e.getValue().sku().startsWith(station+"/")).map(e->Map.entry(e.getKey(),e.getValue())).toList();
            check(index.ready(station).equals(old),"station selection/order/payload mismatch");
            if (!old.isEmpty()) expectFailure(()->index.ready(station).clear());
        }
        check(index.ready("EDIK").isEmpty(),"non-trading station");
    }
    record Product(String item,String variant,int quantity,long price) {}
    private static boolean matches(Product p,String id,String variant,boolean document) {
        return p.item.equals(id) && !document && (p.variant.isEmpty() || p.variant.equals(variant));
    }
    private static void catalogue() {
        for (int round=0;round<300;round++) {
            var items=new ArrayList<Product>();
            for (int i=0;i<200;i++) items.add(new Product("item"+RANDOM.nextInt(25),RANDOM.nextBoolean()?"":"v"+RANDOM.nextInt(9),1+RANDOM.nextInt(64),1+RANDOM.nextInt(50_000)));
            var index=ShopReadIndex.ordered(items,Product::item);
            for (int i=0;i<200;i++) {
                String id="item"+RANDOM.nextInt(30),variant="v"+RANDOM.nextInt(10);
                boolean document=RANDOM.nextBoolean();
                var old=items.stream().filter(p->matches(p,id,variant,document)).findFirst();
                var next=index.getOrDefault(id,List.of()).stream().filter(p->matches(p,id,variant,document)).findFirst();
                check(old.equals(next),"first-match precedence");
                check(index.getOrDefault(id,List.of()).equals(items.stream().filter(p->p.item.equals(id)).toList()),"candidate ordering");
            }
        }
    }
    // Same integer formula as the unchanged Market.marginal body, with the old vs hoisted maximum.
    private static long marginal(long base,int stock,int normal,List<Product> offers,int largest,int discount,EconomyMath.Rates rates) {
        long unit=EconomyMath.bid(base,stock,normal,rates);
        for (var offer:offers) {
            long ask=EconomyMath.ask(offer.price,stock+largest,normal,discount,rates);
            unit=Math.min(unit,EconomyMath.cap(ask,offer.quantity,rates));
        }
        return unit;
    }
    private static void pricing() {
        for (int round=0;round<1200;round++) {
            var offers=new ArrayList<Product>();
            for (int i=0,n=1+RANDOM.nextInt(8);i<n;i++) offers.add(new Product("item","",1+RANDOM.nextInt(64),1+RANDOM.nextInt(100_000)));
            int largest=offers.stream().mapToInt(Product::quantity).max().orElseThrow();
            int stock=RANDOM.nextInt(10000),normal=64+RANDOM.nextInt(10000),discount=RANDOM.nextInt(51);
            long base=RANDOM.nextInt(100_000); int units=1+RANDOM.nextInt(64);
            var rates=new EconomyMath.Rates(RANDOM.nextInt(201),RANDOM.nextInt(81),RANDOM.nextInt(201),RANDOM.nextInt(91),1+RANDOM.nextInt(50));
            long a=0,b=0;
            for (int i=0;i<units;i++) {
                a=Math.addExact(a,marginal(base,stock+i,normal,offers,offers.stream().mapToInt(Product::quantity).max().orElseThrow(),discount,rates));
                b=Math.addExact(b,marginal(base,stock+i,normal,offers,largest,discount,rates));
                check(a==b,"marginal prefix changed");
            }
            check(UsedStock.minimumPrice(a,rates.spread())==UsedStock.minimumPrice(b,rates.spread()),"resale floor changed");
        }
    }
    private static void generations() {
        Map<String,UsedStock.Lot> published=new LinkedHashMap<>();
        String id=new UUID(0,1).toString();
        published.put(id,lot(0,7,false));
        var old=new ShopReadIndex(published);
        var candidate=new LinkedHashMap<>(published);
        UsedStock.release(candidate,sku(0));
        check(old.generic(7,sku(0))==7,"pending counted as ready");
        check(new ShopReadIndex(candidate).generic(7,sku(0))==0,"release invisible");
        check(new ShopReadIndex(published).generic(7,sku(0))==7,"unpublished candidate leaked");
        check(UsedStock.take(candidate,id,sku(0),7)!=null,"take");
        check(new ShopReadIndex(candidate).generic(0,sku(0))==0,"phantom stock after take");
        check(old.ready("HILL").isEmpty(),"old index mutated");
        published.put(id,lot(0,2,true));
        check(new ShopReadIndex(published).generic(2,sku(0))==0,"same id, changed units");
        check(old.generic(2,sku(0))==2,"snapshot must not be live map");
        var replacement=new ShopReadIndex(published);
        expectFailure(()->replacement.ready("HILL").get(0).setValue(lot(0,1,true)));
        check(replacement.ready("HILL").get(0).getValue().units()==2,"mutable entry");
    }
    public static void main(String[] args) {
        compare(Map.of());
        for (int round=0;round<1000;round++) compare(lots(round%129));
        generations(); catalogue(); pricing();
        // Exact algorithmic work counts, not a server benchmark. Baseline workload has 108 rows / 48 lots.
        var sample=lots(48); int stationReady=new ShopReadIndex(sample).ready("HILL").size();
        System.out.printf(Locale.ROOT,"Operation model: 108*48=%d old generic lot visits, 48 new index-build visits, 108 indexed lookups; usedOffers visits 48 -> %d (sample, not captured server data).%n",108*48,stationReady);
        System.out.println("Runtime Optimization probe PASS: "+checks+" checks");
    }
}
