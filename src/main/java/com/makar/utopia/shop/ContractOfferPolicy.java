package com.makar.utopia.shop;

import java.util.*;
import java.util.function.Function;

/** Stable personal offer budget, independent of Minecraft runtime and the UI. */
final class ContractOfferPolicy {
    private ContractOfferPolicy() {}
    static int tier(int completed,int reputation) {
        if (completed>=15 && reputation>=150) return 2;
        if (completed>=5 && reputation>=50) return 1;
        return 0;
    }
    private static <T> boolean take(List<T> pool,List<T> result,Function<T,QuestType> type,QuestType wanted) {
        for (var it=pool.iterator();it.hasNext();) {
            T item=it.next();
            if (type.apply(item)==wanted) { result.add(item); it.remove(); return true; }
        }
        return false;
    }
    private static <T> boolean basic(List<T> pool,List<T> result,Function<T,QuestType> type,QuestType preferred) {
        return take(pool,result,type,preferred) || take(pool,result,type,preferred==QuestType.EASY?QuestType.MEDIUM:QuestType.EASY);
    }
    static <T> List<T> select(List<T> candidates,Function<T,QuestType> type,int tier,Random random) {
        return select(candidates,type,tier,random,item->false);
    }
    /** Shuffle the complete eligible catalogue before retiring completed slots. This keeps the
     * personal ordering and the advanced-slot roll stable throughout a rotation. */
    static <T> List<T> select(List<T> candidates,Function<T,QuestType> type,int tier,Random random,
                              java.util.function.Predicate<T> retired) {
        var pool=new ArrayList<>(candidates); Collections.shuffle(pool,random);
        pool.removeIf(retired);
        var selected=new ArrayList<T>();
        basic(pool,selected,type,QuestType.EASY); basic(pool,selected,type,QuestType.MEDIUM);
        if (tier>0) {
            int roll=random.nextInt(100);
            boolean advanced=tier>=2 && roll<15 && take(pool,selected,type,QuestType.HARD);
            if (!advanced && roll<(tier>=2?50:35)) advanced=take(pool,selected,type,QuestType.RARE);
            if (!advanced) basic(pool,selected,type,random.nextBoolean()?QuestType.EASY:QuestType.MEDIUM);
        }
        return List.copyOf(selected);
    }
}
