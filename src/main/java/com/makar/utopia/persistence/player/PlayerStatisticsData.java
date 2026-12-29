package com.makar.utopia.persistence.player;

import java.util.*;

/** Fixed, append-only field names. Missing counters mean no observations, not reconstructed history. */
public final class PlayerStatisticsData {
    public static final String TAG="utopiaStatisticsV1";
    public enum Key {
        SINCE, FIRST_SEEN, LAST_SEEN, SESSIONS, PLAY_TICKS, LIFE_TICKS, BEST_LIFE_TICKS,
        DEATHS, DEATH_PVP, DEATH_NPC, DEATH_OTHER, DEATH_FALL, DEATH_FIRE, DEATH_DROWN, DEATH_HUNGER, DEATH_EXPLOSION, DEATH_MISC, PVP_KILLS, BANDIT_KILLS, PIER_KILLS,
        FACTORY_KILLS, NORTH_KILLS, OTHER_NPC_KILLS,
        GAME_IN, GAME_OUT, BUY_UNITS, SELL_UNITS, BUY_CENTS, SELL_CENTS, BUY_OPERATIONS, SELL_OPERATIONS,
        CONTRACT_SUCCESS, CONTRACT_FAILURE, CONTRACT_CANCELLED, CONTRACT_EXPIRED, CONTRACT_ALTERNATIVE,
        CONTRACT_CENTS, CRATES, EVENTS, SHIPMENT_CRATES, TROPHY_CENTS, TRAINER_CENTS,
        HILL_BUY_CENTS, HILL_SELL_CENTS, MEDICAL_BUY_CENTS, MEDICAL_SELL_CENTS, MARKET_BUY_CENTS, MARKET_SELL_CENTS, EDIK_BUY_CENTS, EDIK_SELL_CENTS
    }
    private PlayerStatisticsData() {}
    public static long add(long a,long b) {
        if(a<0||b<0)throw new IllegalArgumentException("Negative statistic");
        return a>Long.MAX_VALUE-b?Long.MAX_VALUE:a+b;
    }
    public static long balanceIn(long before,long after) {if(before<0||after<0)throw new IllegalArgumentException("Negative balance");return after>before?after-before:0;}
    public static long adjustBalance(long before,long amount,boolean credit){
        if(before<0||amount<=0||credit&&before>Long.MAX_VALUE-amount||!credit&&before<amount)throw new IllegalArgumentException("Balance limit");
        return credit?before+amount:before-amount;
    }
    public static long balanceOut(long before,long after) {return balanceIn(after,before);}
    public static long get(Map<Key,Long> m,Key k){return m.getOrDefault(k,0L);}
    public static void increment(Map<Key,Long> m,Key k,long n){if(n<0)throw new IllegalArgumentException("Negative statistic");if(n>0)m.put(k,add(get(m,k),n));}
    public static void begin(Map<Key,Long> m,long now){if(now<=0)throw new IllegalArgumentException("Invalid statistics time");m.putIfAbsent(Key.SINCE,now);}
    /** Validation shared by offline profile decoder and runtime. No arbitrary strings or lists. */
    public static Map<Key,Long> decode(Map<String,Long> values) {
        var out=new EnumMap<Key,Long>(Key.class);
        for(var e:values.entrySet()) {var k=Key.valueOf(e.getKey());if(e.getValue()==null||e.getValue()<0)throw new IllegalArgumentException("Invalid statistic "+k);out.put(k,e.getValue());}
        if(get(out,Key.SINCE)<=0 || (get(out,Key.FIRST_SEEN)>0 && get(out,Key.LAST_SEEN)<get(out,Key.FIRST_SEEN))
                || get(out,Key.LIFE_TICKS)>get(out,Key.BEST_LIFE_TICKS))throw new IllegalArgumentException("Invalid statistics dates/life");
        return out;
    }
}
