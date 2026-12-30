package com.makar.utopia.shop;

import java.util.*;
import java.util.function.Function;

/** Stable personal offer budget, independent of Minecraft runtime and the UI. */
final class ContractOfferPolicy {
    private ContractOfferPolicy() {}
    record Requirement(int contracts,int reputation) {
        boolean met(int completed,int rep) { return completed>=contracts && rep>=reputation; }
    }
    static final Requirement RARE=new Requirement(3,25), HARD=new Requirement(8,75);

    static int tier(int completed,int reputation) {
        return HARD.met(completed,reputation)?2:RARE.met(completed,reputation)?1:0;
    }

    static QuestType extra(int tier,int roll) {
        if (tier>=2 && roll<25) return QuestType.HARD;
        if (tier>0 && roll<(tier>=2?75:60)) return QuestType.RARE;
        return null;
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
        // The extra slot's category must not depend on the catalogue size.
        int roll=random.nextInt(100);
        var pool=new ArrayList<>(candidates);
        Collections.shuffle(pool,random);
        pool.removeIf(retired);
        var selected=new ArrayList<T>();
        basic(pool,selected,type,QuestType.EASY); basic(pool,selected,type,QuestType.MEDIUM);
        if (tier>0) {
            var wanted=extra(tier,roll);
            if (wanted==null || !take(pool,selected,type,wanted))
                basic(pool,selected,type,random.nextBoolean()?QuestType.EASY:QuestType.MEDIUM);
        }
        return List.copyOf(selected);
    }
}
