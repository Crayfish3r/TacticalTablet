package com.makar.utopia.shop;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.makar.utopia.Utopia;
import com.makar.utopia.persistence.DurableFiles;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import java.io.IOException;
import java.nio.file.Files;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;

/** Settings read once at start; existing saved deliveries retain their quantities and deadlines. */
final class LogisticsConfig {
    record Route(int minMinutes,int maxMinutes,int lines,int minPacks,int maxPacks) {}
    private final Map<Shop.Station,Route> routes;
    private final Map<ShopMenu.Category,Integer> delays;
    final int contractLines,eventLines;
    private LogisticsConfig(Map<Shop.Station,Route> routes,Map<ShopMenu.Category,Integer> delays,int contractLines,int eventLines) {
        this.routes=Map.copyOf(routes); this.delays=Map.copyOf(delays);
        this.contractLines=contractLines; this.eventLines=eventLines;
    }
    Route route(Shop.Station t) { return routes.get(t); }
    long delay(ShopMenu.Category c) { return delays.get(c)*1000L; }
    static LogisticsConfig load(MinecraftServer server) throws IOException {
        var path=server.getWorldPath(LevelResource.ROOT).resolve("serverconfig/utopia/logistics.json");
        if (Files.notExists(path)) {
            try (var in=Utopia.class.getResourceAsStream("/defaults/utopia/logistics.json")) {
                if (in==null) throw new IOException("Missing logistics defaults");
                DurableFiles.write(path,in.readAllBytes());
            }
        }
        if (Files.size(path)>32768) throw new IOException("Oversized logistics config");
        try {
            var root=JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            keys(root,Set.of("format","intakeSeconds","routes","contractLines","eventLines"));
            number(root,"format",1,1);
            var intake=root.getAsJsonObject("intakeSeconds");
            keys(intake,Set.of("WEAPONS","ATTACHMENTS","AMMO","GEAR","FOOD"));
            var delays=new EnumMap<ShopMenu.Category,Integer>(ShopMenu.Category.class);
            for (var c:ShopMenu.Category.values()) delays.put(c,number(intake,c.name(),0,3600));
            var rs=root.getAsJsonObject("routes"); keys(rs,Set.of("HILL","MEDICAL","MARKET"));
            var routes=new EnumMap<Shop.Station,Route>(Shop.Station.class);
            for (var t:Shop.Station.values()) {
                if (t==Shop.Station.EDIK) continue;
                var o=rs.getAsJsonObject(t.name()); keys(o,Set.of("minMinutes","maxMinutes","lines","minPacks","maxPacks"));
                int min=number(o,"minMinutes",1,1440),max=number(o,"maxMinutes",min,1440);
                int packs=number(o,"minPacks",1,16);
                routes.put(t,new Route(min,max,number(o,"lines",1,64),packs,number(o,"maxPacks",packs,16)));
            }
            return new LogisticsConfig(routes,delays,number(root,"contractLines",1,64),number(root,"eventLines",1,64));
        } catch (RuntimeException ex) { throw new IOException("Invalid logistics config: "+path,ex); }
    }
    private static void keys(JsonObject o,Set<String> expected) {
        if (o==null || !o.keySet().equals(expected)) throw new IllegalArgumentException("Expected fields: "+expected);
    }
    private static int number(JsonObject o,String key,int min,int max) {
        var value=o.get(key).getAsJsonPrimitive();
        if (!value.isNumber() || !value.getAsString().matches("[0-9]+")) throw new IllegalArgumentException("Expected integer: "+key);
        int n=Integer.parseInt(value.getAsString());
        if (n<min || n>max) throw new IllegalArgumentException("Out of range: "+key);
        return n;
    }
}
