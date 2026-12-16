package com.makar.utopia.shop;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.UUID;

/** A single apartment. The contract and its post-combat loot have independent deadlines. */
public record PressureRun(UUID id,UUID owner,long until,long lootUntil) {
    public boolean live(long now) { return until>now; }
    public boolean searching(long now) { return live(now) && lootUntil==0; }
    public boolean loot(long now) { return now<lootUntil; }
    PressureRun finish(long now) { return new PressureRun(id,owner,until,now+600_000L); }
    PressureRun release() { return new PressureRun(id,owner,0,lootUntil); }

    // Stable per run so that independently loaded barrels always agree on the total.
    List<List<Integer>> drinks() {
        var random=new Random(id.getMostSignificantBits()^id.getLeastSignificantBits());
        var flavors=new ArrayList<>(List.of(0,1,2,3));
        int size=8+random.nextInt(3);
        while (flavors.size()<size) flavors.add(random.nextInt(4));
        Collections.shuffle(flavors,random);
        List<List<Integer>> result=new ArrayList<>();
        for (int i=0;i<5;i++) result.add(new ArrayList<>());
        for (int i=0;i<size;i++) result.get(i<5?i:random.nextInt(5)).add(flavors.get(i));
        return result;
    }
}
