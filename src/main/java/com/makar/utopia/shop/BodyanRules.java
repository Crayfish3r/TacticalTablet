package com.makar.utopia.shop;

import com.makar.utopia.boundary.Polygon;
import com.makar.utopia.boundary.Polygon.Point;

import java.util.List;

public final class BodyanRules {
    private BodyanRules() {}

    public static final int MIN_X=111, MAX_X=129, MIN_Z=164, MAX_Z=264;
    public static boolean port(int x,int z) {
        return x>=MIN_X && x<=MAX_X && z>=MIN_Z && z<=MAX_Z;
    }

    record Report(int dollars,int reputation,boolean gift,String reply) {}
    static Report report(int counted,int total) {
        if (counted<1 || counted>total) throw new IllegalArgumentException("Invalid stock count");
        if (counted==total) return new Report(50,20,true,
                "Просто охуе##о! Спасибо! Забирай оплату, дружище! Где ты такому счёту научился, хе-хе!");
        if (5L*counted>=4L*total) return new Report(35,10,false,
                "Ого, ну совсем немного нае##ли, жить можно! Получай оплату!");
        if (5L*counted>=3L*total) return new Report(15,0,false,"Мда, ну ладно... пойдёт.");
        return new Report(0,-10,false,"Ты издеваешься? Думаешь я поверю, что там так мало?!");
    }

    static final Polygon QUIET_AREA=new Polygon(List.of(new Point(19,-305),new Point(70,-305),
            new Point(69,-337),new Point(15,-339)));
    record Barrel(int x,int y,int z) {}
    static final List<Barrel> BARRELS=List.of(new Barrel(30,71,-325),new Barrel(30,70,-323),
            new Barrel(30,71,-321),new Barrel(53,71,-324),new Barrel(53,71,-326),
            new Barrel(53,74,-322),new Barrel(53,74,-326),new Barrel(53,75,-327));

    static final int SALE=35, TRUST=10, LOSS=20;
    static final long DELAY=300_000L;
    static boolean due(long at,long now) { return at>0 && now>=at; }
}
