package com.makar.utopia.shop;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Read-only derivations. Never used to authorize or mutate a transaction. */
final class ShopReadIndex {
    private final Map<String,Integer> readyUnits;
    private final Map<String,List<Map.Entry<String,UsedStock.Lot>>> readyByStation;

    ShopReadIndex(Map<String,UsedStock.Lot> lots) {
        var units=new HashMap<String,Integer>();
        var stations=new HashMap<String,List<Map.Entry<String,UsedStock.Lot>>>();
        for (var entry:lots.entrySet()) {
            var lot=entry.getValue();
            if (!lot.ready()) continue;
            units.merge(lot.sku(),lot.units(),Math::addExact);
            String station=lot.sku().substring(0,lot.sku().indexOf('/'));
            stations.computeIfAbsent(station,k->new ArrayList<>()).add(Map.entry(entry.getKey(),lot));
        }
        stations.replaceAll((key,values)->List.copyOf(values));
        readyUnits=Map.copyOf(units);
        readyByStation=Map.copyOf(stations);
    }

    int generic(int shelf,String sku) {
        int n=shelf-readyUnits.getOrDefault(sku,0);
        if (n<0) throw new IllegalStateException("Secondary stock exceeds shelf: "+sku);
        return n;
    }

    List<Map.Entry<String,UsedStock.Lot>> ready(String station) {
        return readyByStation.getOrDefault(station,List.of());
    }

    /** Group immutable catalogue entries without changing first-match precedence. */
    static <K,V> Map<K,List<V>> ordered(List<V> source,Function<V,K> key) {
        var result=new HashMap<K,List<V>>();
        for (V value:source) result.computeIfAbsent(key.apply(value),k->new ArrayList<>()).add(value);
        result.replaceAll((k,values)->List.copyOf(values));
        return Map.copyOf(result);
    }
}
