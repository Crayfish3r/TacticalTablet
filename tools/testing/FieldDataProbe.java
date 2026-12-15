package com.makar.utopia.shop;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;

import java.nio.file.*;
import java.util.*;

public class FieldDataProbe {
    public static void main(String[] args) throws Exception {
        var data=JsonParser.parseString(Files.readString(Path.of("src/main/resources/defaults/utopia/field-stock.json"))).getAsJsonObject();
        int n=0;
        for (String name:data.keySet()) for(var row:data.getAsJsonArray(name)) {
            var tag=TagParser.parseTag(row.getAsString());
            if (tag.getString("id").isBlank() || tag.getByte("Count")<=0 || tag.contains("Slot")) throw new AssertionError(name);
            n++;
        }
        if (n!=55) throw new AssertionError("entries "+n);
        var a=new Market.Ledger(new HashMap<>(),new HashMap<>(),0);
        var b=new Market.Ledger(Map.of("test",new MarketRules.Stock(2,300)),Map.of("HILL",1L),125);
        var prepared=new Market.Prepared(a,b,UUID.randomUUID(),UUID.randomUUID());
        var gson=new Gson();
        var copy=gson.fromJson(gson.toJson(prepared),Market.Prepared.class);
        var p=new CompoundTag();
        if (!copy.recover(p).equals(a)) throw new AssertionError("rollback");
        p.putUUID("UtopiaMarketTxn",UUID.randomUUID());
        if (!copy.recover(p).equals(a)) throw new AssertionError("stale");
        p.putUUID("UtopiaMarketTxn",prepared.token());
        if (!copy.recover(p).equals(b)) throw new AssertionError("committed");
        var won=a.award(125);
        if (won==null || won.award(125)!=null || won.award(124)!=null || won.award(126)==null)
            throw new AssertionError("winner exclusivity");
        System.out.println("FIELD_DATA_PROBE PASSED 55 SNBT entries and transaction recovery");
    }
}
