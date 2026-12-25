package com.makar.utopia.shop;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.makar.utopia.Utopia;
import com.makar.utopia.persistence.DurableFiles;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Restart-only parameters. The old ledger's wall-clock tick units are intentionally unchanged. */
final class MarketConfig {
    private static final int LIMIT=4096;
    private record Override(Integer normal,Integer pack,Integer capacity) {}
    private final Map<String,Override> overrides;
    final EconomyMath.Rates rates;
    final int multiplier, resaleMarkup;
    private MarketConfig(EconomyMath.Rates rates,int multiplier,int resaleMarkup,Map<String,Override> overrides) {
        this.rates=rates; this.multiplier=multiplier; this.resaleMarkup=resaleMarkup;
        this.overrides=Map.copyOf(overrides);
    }
    static MarketConfig load(MinecraftServer server) throws IOException {
        var path=server.getWorldPath(LevelResource.ROOT).resolve("serverconfig/utopia/economy.json");
        if (Files.notExists(path)) {
            try (var in=Utopia.class.getResourceAsStream("/defaults/utopia/economy.json")) {
                if (in==null) throw new IOException("Missing economy defaults");
                DurableFiles.write(path,in.readAllBytes());
            }
        }
        if (Files.size(path)>131072) throw new IOException("Oversized economy config: "+path);
        try {
            var root=JsonParser.parseString(Files.readString(path,StandardCharsets.UTF_8)).getAsJsonObject();
            keys(root,Set.of("format","askShortagePercent","askSurplusDiscountPercent","bidShortagePercent",
                    "bidSurplusDiscountPercent","minimumSpreadPercent","capacityMultiplier","resaleMarkupPercent","overrides"));
            if (number(root,"format",1,1,1)!=1) throw new IllegalArgumentException("format");
            var rates=new EconomyMath.Rates(number(root,"askShortagePercent",60,0,200),
                    number(root,"askSurplusDiscountPercent",20,0,80),number(root,"bidShortagePercent",60,0,200),
                    number(root,"bidSurplusDiscountPercent",65,0,90),number(root,"minimumSpreadPercent",5,1,50));
            var entries=new HashMap<String,Override>();
            if (root.has("overrides")) {
                var obj=root.getAsJsonObject("overrides");
                if (obj.size()>256) throw new IllegalArgumentException("Too many stock overrides");
                for (var entry:obj.entrySet()) {
                    var data=entry.getValue().getAsJsonObject();
                    keys(data,Set.of("normalUnits","restockUnits","capacityUnits"));
                    entries.put(entry.getKey(),new Override(optional(data,"normalUnits"),optional(data,"restockUnits"),optional(data,"capacityUnits")));
                }
            }
            return new MarketConfig(rates,number(root,"capacityMultiplier",4,1,10),
                    number(root,"resaleMarkupPercent",80,10,300),entries);
        } catch (RuntimeException ex) { throw new IOException("Invalid economy config: "+path,ex); }
    }
    private static void keys(JsonObject o,Set<String> allowed) {
        for (String key:o.keySet()) if (!allowed.contains(key)) throw new IllegalArgumentException("Unknown economy field: "+key);
    }
    private static Integer optional(JsonObject o,String key) { return o.has(key)?number(o,key,1,1,LIMIT):null; }
    private static int number(JsonObject o,String key,int fallback,int min,int max) {
        if (!o.has(key)) return fallback;
        var value=o.get(key).getAsJsonPrimitive();
        if (!value.isNumber() || !value.getAsString().matches("[0-9]+")) throw new IllegalArgumentException("Expected integer: "+key);
        int n=Integer.parseInt(value.getAsString());
        if (n<min || n>max) throw new IllegalArgumentException("Out of range: "+key);
        return n;
    }
    MarketRules.Policy policy(String key,MarketRules.Policy fallback) {
        var o=overrides.get(key);
        if (o==null) return fallback;
        int n=o.normal()==null?fallback.normal():o.normal();
        int pack=o.pack()==null?fallback.pack():o.pack();
        if (pack>n || n>LIMIT) throw new IllegalArgumentException("Invalid stock policy: "+key);
        return new MarketRules.Policy(n,pack,fallback.orders(),fallback.passive());
    }
    int capacity(String key,MarketRules.Policy p) {
        var o=overrides.get(key);
        int n=o!=null && o.capacity()!=null?o.capacity():Math.min(LIMIT,p.normal()*multiplier);
        if (n<p.normal()) throw new IllegalArgumentException("Capacity below normal: "+key);
        return n;
    }
    void validateKeys(Set<String> keys) {
        for (String key:overrides.keySet()) if (!keys.contains(key)) {
            if (Market.historicalBuyback(key)) Utopia.LOGGER.info("Inactive buyback-only stock override retained: {}",key);
            else throw new IllegalArgumentException("Unknown stock key: "+key);
        }
    }
    long resaleBase(long buy,long sell,int quantity) {
        return buy>0?buy:Math.max(1,(sell*quantity*(100+resaleMarkup)+99)/100);
    }
}
