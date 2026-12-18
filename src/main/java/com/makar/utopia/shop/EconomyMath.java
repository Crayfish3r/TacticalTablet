package com.makar.utopia.shop;

/** Integer cents and physical units; independent of Minecraft and persistence. */
final class EconomyMath {
    record Rates(int askShortage, int askSurplus, int bidShortage, int bidSurplus, int spread) {
        Rates {
            if (askShortage<0 || askShortage>200 || askSurplus<0 || askSurplus>80
                    || bidShortage<0 || bidShortage>200 || bidSurplus<0 || bidSurplus>90
                    || spread<1 || spread>50) throw new IllegalArgumentException("Invalid economy rates");
        }
    }
    static final Rates DEFAULT = new Rates(60,20,60,65,5);
    private EconomyMath() {}

    static int rate(int stock,int normal,int shortage,int surplus) {
        if (stock<0 || normal<=0) throw new IllegalArgumentException("Invalid stock");
        long delta=(long)normal-stock;
        return delta>=0 ? 100+(int)(delta*shortage/normal)
                : 100-(int)Math.min(surplus,-delta*surplus/normal);
    }
    static long ask(long base,int stock,int normal,int discount,Rates rates) {
        long market=(base*rate(stock,normal,rates.askShortage(),rates.askSurplus())+50)/100;
        return Math.max(1,(market*(100-discount)+50)/100);
    }
    static long bid(long base,int stock,int normal,Rates rates) {
        return base<=0?0:Math.max(1,base*rate(stock,normal,rates.bidShortage(),rates.bidSurplus())/100);
    }
    /** Cap each marginal buyback against the cheapest possible same-store purchase,
     * including reputation and bundle discount. Caller projects stock by max bundle size. */
    static long cap(long ask,int bundle,Rates rates) {
        return ask*(100-rates.spread())/100/bundle;
    }
    /** Do not discard excess or clamp old stock after a config change. Withdrawals always reduce it. */
    static int adjust(int current,int units,int capacity) {
        long next=(long)current+units;
        return next<0 || next>Integer.MAX_VALUE || units>0 && next>capacity ? -1 : (int)next;
    }
    static int room(int stock,int capacity) { return Math.max(0,capacity-stock); }
}
