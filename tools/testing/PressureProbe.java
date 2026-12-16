package com.makar.utopia.shop;

import com.google.gson.Gson;
import net.minecraft.nbt.CompoundTag;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

public final class PressureProbe {
    static void check(boolean value,String label) {
        if (!value) throw new AssertionError(label);
    }
    public static void main(String[] args) throws Exception {
        var config=Files.readString(Path.of("src/main/resources/defaults/utopia/contracts.json"));
        var job=ContractBook.parse(config).withPartners().find("pressure");
        check(job.duration()==90 && QuestType.of(job.id())==QuestType.RARE && job.brief().isEmpty(),"hidden rare offer");
        check(job.steps().size()==1 && !job.step(0).delivery() && job.step(1)==null,"no drink hand-in");
        var tag=new CompoundTag();
        tag.putLong("until",Long.MAX_VALUE);
        check(Pressure.scene(tag)==null,"legacy has no encounter");
        tag.putUUID(Pressure.KEY,UUID.randomUUID());
        check(Pressure.scene(tag).options().get(0).id().equals("pressure_yes"),"intro");
        tag.putBoolean("briefed",true);
        check(Pressure.scene(tag)==null,"accepted");
        tag.putInt("step",1);
        check(Pressure.scene(tag).options().get(0).id().equals("pressure_done"),"final answer");
        tag.putLong("until",1);
        check(Pressure.scene(tag)==null,"expired");
        var gson=new Gson();
        var legacy=gson.fromJson("{\"goods\":{},\"orders\":{},\"event\":2}",Market.Ledger.class);
        var sizes=new HashSet<Integer>();
        for (int i=0;i<1000;i++) {
            var active=new PressureRun(new UUID(12,i),new UUID(0,22),1000000,0);
            check(active.searching(99) && !active.live(1000000) && !active.loot(99),"deadlines");
            var done=active.finish(100);
            check(done.live(101) && !done.searching(101) && done.loot(101),"await return");
            var released=done.release();
            check(!released.live(101) && released.loot(600099) && !released.loot(600100),"ten minutes");
            var ledger=legacy.withPressure(released).copy().award(3);
            var saved=gson.fromJson(gson.toJson(ledger),Market.Ledger.class).pressure();
            var barrels=saved.drinks();
            check(barrels.equals(released.drinks()) && barrels.size()==5 && barrels.stream().noneMatch(List::isEmpty),"stable layout");
            var loot=barrels.stream().flatMap(List::stream).toList();
            check(new HashSet<>(loot).equals(Set.of(0,1,2,3)),"four flavors");
            sizes.add(loot.size());
        }
        check(sizes.equals(Set.of(8,9,10)),"quantity");
        System.out.println("PRESSURE_PROBE PASSED");
    }
}
