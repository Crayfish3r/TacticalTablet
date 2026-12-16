package com.makar.utopia.shop;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import net.minecraft.nbt.CompoundTag;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.Objects;
import java.util.zip.ZipFile;

public final class TrainingProbe {
    private static void check(boolean condition,String label) {
        if (!condition) throw new AssertionError(label);
    }

    private static void walk(JsonElement node,TrainingSkill parent,EnumSet<TrainingSkill> actual) {
        var key=node.isJsonPrimitive()?node.getAsString():node.getAsJsonObject().get("action").getAsString();
        check(key.startsWith("parcool:"),key);
        var skill=TrainingSkill.find(key.substring("parcool:".length()));
        check(skill!=null && skill.parent==parent,key+" parent");
        check(actual.add(skill),key+" duplicate");
        if (node.isJsonObject()) for (var child:node.getAsJsonObject().getAsJsonArray("children"))
            walk(child,skill,actual);
    }

    public static void main(String[] args) throws Exception {
        var actual=EnumSet.noneOf(TrainingSkill.class);
        try (var jar=new ZipFile(args[0])) {
            for (var branch:new String[]{"runs","hang","crawl"}) {
                var entry=Objects.requireNonNull(jar.getEntry("data/parcool/parcool/skilltree/"+branch+".json"));
                try (var reader=new InputStreamReader(jar.getInputStream(entry),StandardCharsets.UTF_8)) {
                    walk(JsonParser.parseReader(reader),null,actual);
                }
            }
        }
        check(actual.size()==22 && actual.equals(EnumSet.allOf(TrainingSkill.class)),"complete tree");
        var journal=new CompoundTag();
        var roots=EnumSet.noneOf(TrainingSkill.class);
        for (var skill:actual) {
            if (TrainingProgress.learned(journal,skill)) roots.add(skill);
            check(!skill.controls.isBlank() && !skill.description.isBlank(),skill.id());
        }
        check(roots.equals(EnumSet.of(TrainingSkill.FAST_RUN,TrainingSkill.HANG_ON,TrainingSkill.CRAWL)),"three roots");
        for (var skill:actual) {
            check(!skill.canLearn(s->TrainingProgress.learned(journal,s),0),"empty wallet");
        }
        check(!TrainingSkill.BREAKFALL.canLearn(s->TrainingProgress.learned(journal,s),1),"missing parent");
        check(TrainingSkill.VAULT.canLearn(s->TrainingProgress.learned(journal,s),1),"first specialization");
        TrainingProgress.record(journal,TrainingSkill.VAULT);
        var reloaded=journal.copy();
        check(TrainingProgress.learned(reloaded,TrainingSkill.VAULT),"saved skill");
        check(!TrainingSkill.VAULT.canLearn(s->TrainingProgress.learned(reloaded,s),1),"no repeat purchase");
        check(TrainingSkill.BREAKFALL.canLearn(s->TrainingProgress.learned(reloaded,s),1),"unlock next skill");
        var token=MarketRules.policy("MARKET","GEAR","trainer_token",1);
        check(token.normal()==1 && !MarketRules.unlock(3,token) && MarketRules.unlock(4,token),"limited market stock");
        long previous=0;
        for (var offer:SupplyPrices.HILL_FOOD) {
            long bid=SupplyPrices.trainerBid(offer.id());
            if (bid==0) continue;
            check(bid>previous && bid>offer.buyback(),"trainer premium "+offer.id());
            check(bid*offer.quantity()<ContractBook.price(offer.price(),1000),"no checkout loop "+offer.id());
            previous=bid;
        }
        System.out.println("TRAINING_PROBE PASSED");
    }
}
