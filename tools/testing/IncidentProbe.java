package com.makar.utopia.boundary;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import java.nio.file.*;
import java.util.*;

public final class IncidentProbe {
    public static void main(String[] args) throws Exception {
        var root=Path.of("src/main/resources/defaults/utopia");
        var gson=new Gson();
        var sites=gson.fromJson(Files.readString(root.resolve("incidents.json")),IncidentSite[].class);
        check(sites.length==3);
        var shipment=gson.fromJson(Files.readString(root.resolve("supply.json")),IncidentSite.class);
        var areaSupply=shipment.polygon(null);
        shipment.validate(areaSupply);
        check(shipment.shipment() && shipment.crates().size()==10 && shipment.npcs().size()==5);
        check(areaSupply.vertices().size()==4 && areaSupply.contains(-109,-114));
        check(shipment.crates().stream().allMatch(p -> areaSupply.contains(p.get(0),p.get(2))));
        check(shipment.npcs().stream().anyMatch(p -> !areaSupply.contains(p.get(0),p.get(2))));
        for (String config:List.of("lesetsk.json","lesetsk-7038588.json")) {
            var points=JsonParser.parseString(Files.readString(root.resolve(config))).getAsJsonObject()
                    .getAsJsonObject("zones").getAsJsonArray("black_market");
            var market=new Polygon(points.asList().stream().map(p -> new Polygon.Point(
                    p.getAsJsonArray().get(0).getAsDouble(),p.getAsJsonArray().get(1).getAsDouble())).toList());
            for (var site:sites) {
                var area=site.polygon(market);
                site.validate(area);
                check(gson.fromJson(gson.toJson(area),Polygon.class).equals(area));
                check(site.count(2)==(site.owner().equals("HILL")?5:4));
                check(site.count(10)==site.npcs().size());
                check(site.count(1)<site.count(3));
                check(!area.contains(60,22));
                check(site.crates().size()==(site.owner().equals("MEDICAL")?7:8));
            }
        }
        check(sites[0].drop()==30 && sites[0].price()==5);
        System.out.println("INCIDENT_PROBE PASSED");
    }
    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }
}
