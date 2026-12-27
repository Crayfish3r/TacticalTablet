package com.makar.utopia.shop;

import java.util.Map;

/** A paid half-pair reserves one shelf position, but cannot be purchased. */
final class PlateStock {
    private static final String PREFIX="platePair/";
    private PlateStock() {}

    static long clear(Map<String,Long> orders,String station) {
        String prefix=PREFIX+station+"/";
        long count=orders.keySet().stream().filter(k->k.startsWith(prefix)).count();
        orders.keySet().removeIf(k->k.startsWith(prefix));
        return count;
    }

    static int remainder(Map<String,Long> orders,String sku) {
        long value=orders.getOrDefault(PREFIX+sku,0L);
        if (value!=0 && value!=1) throw new IllegalArgumentException("Invalid plate remainder");
        return (int)value;
    }
    static void validate(Map<String,Long> orders) {
        orders.forEach((key,value)->{
            if (key.startsWith(PREFIX) && (value!=1L || !key.substring(PREFIX.length()).matches(
                    "(HILL|MARKET)/(packengine:fracturepoint_(kevlar_plate_level_iiia|polyethylene_plate_level_iii|ceramic_plate_level_iv|steel_plate_level_iii|composite_plate_level_iv)|utopia:crowbar|flashlightmod:battery|fracturepoint:nvg_battery)/")))
                throw new IllegalArgumentException("Invalid plate reservation: "+key);
        });
    }
    static int room(int occupied,int capacity,int remainder) {
        return occupied>capacity?0:2*(capacity-occupied)+remainder;
    }
    static int extra(int accepted,int remainder) {
        return (accepted+1-remainder)/2;
    }
    static int recycle(Map<String,Long> orders,String sku,int accepted) {
        if (accepted<1 || accepted>64) throw new IllegalArgumentException("Invalid plate quantity");
        int total=accepted+remainder(orders,sku);
        if (total%2==0) orders.remove(PREFIX+sku);
        else orders.put(PREFIX+sku,1L);
        return total/2;
    }
}
