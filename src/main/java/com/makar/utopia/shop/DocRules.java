package com.makar.utopia.shop;

import com.makar.utopia.boundary.Polygon;
import com.makar.utopia.boundary.Polygon.Point;

import java.util.List;

public final class DocRules {
    public static final String KEY="UtopiaDocOrder";
    private DocRules() {}

    record Place(int x,int y,int z) {}
    record Site(Place meeting,Place crate,Place smoke) {}
    static final List<Site> SITES=List.of(
            new Site(new Place(-84,63,-195),new Place(-82,63,-197),new Place(-140,106,-218)),
            new Site(new Place(232,69,-123),new Place(230,69,-127),new Place(221,91,-66)));

    static final int ARRIVAL=5, PICKUP=4, SEARCH=22, WAIT=100;
    static final String PHARMACY="pharmacy";
    public static final Polygon AREA=new Polygon(List.of(new Point(-188,-292),new Point(-187,-359),
            new Point(-131,-357),new Point(-130,-291)));

    static boolean courier(String id) {
        return switch (id) {
            case "sterile_gauze","israeli_bandage","pfizer_ibuprofen","saline_iv_500ml" -> true;
            default -> false;
        };
    }

    static int chooseSite(int first,int second,int roll) {
        return first==second?roll:first<second?0:1;
    }

    static boolean waited(int arrival,int tick) {
        return tick-arrival>=WAIT;
    }

    // One random consignment per crate, reproducible on retries with a full inventory.
    static int[] loot(long seed,long position,int types) {
        var random=new java.util.Random(seed ^ position);
        int[] counts=new int[types];
        int size=1+random.nextInt(3);
        for (int i=0;i<size;i++) counts[random.nextInt(types)]++;
        return counts;
    }

    record Payout(int dollars,int reputation,String reply) {}
    static Payout payout(int count,int total) {
        if (count<=0 || count>total) throw new IllegalArgumentException("Invalid pharmacy count");
        if (count==total) return new Payout(50,20,
                "Ты случайно не работал на складе потерянных вещей? Нет? Хм... Спасибо за работу, получай оплату!");
        return new Payout(10+(int)(40L*(count-1)/(total-1)),4+(int)(16L*(count-1)/(total-1)),
                "И на том спасибо. Вот оплата, бывай.");
    }
}
