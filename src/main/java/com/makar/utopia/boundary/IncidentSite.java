package com.makar.utopia.boundary;

import java.util.*;

record IncidentSite(String id,String title,String owner,int minutes,int drop,List<Integer> center,
                    List<List<Integer>> area,List<List<Integer>> npcs,List<List<Integer>> crates) {
    Polygon polygon(Polygon market) {
        if (area.isEmpty()) return Objects.requireNonNull(market,"Missing black_market");
        return new Polygon(area.stream().map(p -> new Polygon.Point(p.get(0),p.get(1))).toList());
    }

    void validate(Polygon polygon) {
        if (!id.matches("[a-z_]{1,24}") || title.isBlank() || title.length()>64 || minutes<1 || minutes>90
                || drop<0 || drop>100 || npcs.isEmpty() || npcs.size()>32 || crates.size()<minimum()
                || crates.size()>64 || !Set.of("HILL","MEDICAL","MARKET").contains(owner))
            throw new IllegalArgumentException("Invalid incident "+id);
        var points=new HashSet<List<Integer>>();
        for (var group:List.of(npcs,crates,List.of(center))) for (var p:group) {
            if (p.size()!=3 || p.get(1)<-64 || p.get(1)>319 || (!(shipment() && group==npcs) && !polygon.contains(p.get(0)+0.5,p.get(2)+0.5))
                    || (shipment() && group==npcs && Math.hypot(p.get(0)-center.get(0),p.get(2)-center.get(2))>100)
                    || (p!=center && !points.add(p)))
                throw new IllegalArgumentException(id+" invalid point "+p);
        }
    }

    boolean shipment() { return id.equals("supply"); }

    int count(int online) {
        int base=online<=1?3:online==2?4:online<=4?5:6;
        return Math.min(npcs.size(),base+(owner.equals("HILL")?(online>=5?2:1):0));
    }
    int minimum() { return shipment()?1:owner.equals("HILL")?3:2; }
    int weight() { return shipment()?35:owner.equals("HILL")?25:owner.equals("MARKET")?35:40; }
    int price() { return owner.equals("HILL")?8:owner.equals("MARKET")?5:4; }
}
