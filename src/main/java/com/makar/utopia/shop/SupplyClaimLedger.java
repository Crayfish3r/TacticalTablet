package com.makar.utopia.shop;

import java.util.Map;

/** A durable high-water mark per position, not a permanent ban on that position.
 * Never delete a high-water mark just because its chunk is unloaded or a deadline passed.
 * All modifications belong to the candidate Market ledger and its existing WAL. */
final class SupplyClaimLedger {
    private static final String PREFIX="supplyClaim/";
    // Optional derived metadata; old checkpoints are readable and indexed on load.
    private static final String COUNT="supplyClaimCount";
    // Bound storage independently of the size of the rest of the market checkpoint.
    static final int MAX_POSITIONS=8192;
    private SupplyClaimLedger() {}
    private static String key(String dimension,long pos) { return PREFIX+dimension+"/"+pos; }
    static long nextGeneration(Map<String,Long> orders,String dimension,long pos) {
        return Math.addExact(orders.getOrDefault(key(dimension,pos),0L),1L);
    }
    static boolean claimed(Map<String,Long> orders,String dimension,long pos,long generation) {
        return generation>0 && generation<=orders.getOrDefault(key(dimension,pos),0L);
    }
    static int positionCount(Map<String,Long> orders) {
        Long cached=orders.get(COUNT);
        return cached!=null?Math.toIntExact(cached):(int)orders.keySet().stream().filter(k->k.startsWith(PREFIX)).count();
    }
    static boolean indexCount(Map<String,Long> orders) {
        if (orders.containsKey(COUNT)) return false;
        orders.put(COUNT,(long)positionCount(orders)); return true;
    }
    static boolean hasRoom(Map<String,Long> orders) { return positionCount(orders)<MAX_POSITIONS; }
    static int warningLevel(int count) {
        return count>=MAX_POSITIONS?3:count*10>=MAX_POSITIONS*9?2:count*4>=MAX_POSITIONS*3?1:0;
    }
    static boolean canClaim(Map<String,Long> orders,String dimension,long pos,long generation) {
        return generation>0 && generation==nextGeneration(orders,dimension,pos)
                && (orders.containsKey(key(dimension,pos)) || hasRoom(orders));
    }
    static boolean claim(Map<String,Long> orders,String dimension,long pos,long generation) {
        // Only the next generation can be claimed, including legacy generation 1.
        if (!canClaim(orders,dimension,pos,generation)) return false;
        String key=key(dimension,pos);
        int count=positionCount(orders)+(orders.containsKey(key)?0:1);
        orders.put(key,generation); orders.put(COUNT,(long)count); return true;
    }
    static void validate(Map<String,Long> orders) {
        int count=0;
        for (var entry:orders.entrySet()) {
            String key=entry.getKey(); if (!key.startsWith(PREFIX)) continue;
            int sep=key.lastIndexOf('/');
            if (++count>MAX_POSITIONS || sep<=PREFIX.length() || entry.getValue()==null
                    || entry.getValue()<=0 || entry.getValue()>=Long.MAX_VALUE-1)
                throw new IllegalArgumentException("Invalid supply claim: "+key);
            String dimension=key.substring(PREFIX.length(),sep),position=key.substring(sep+1);
            if (!dimension.matches("[a-z0-9_.-]+:[a-z0-9_./-]+") || !Long.toString(Long.parseLong(position)).equals(position))
                throw new IllegalArgumentException("Invalid supply claim key: "+key);
        }
        if (orders.containsKey(COUNT) && !Long.valueOf(count).equals(orders.get(COUNT)))
            throw new IllegalArgumentException("Supply claim count mismatch");
    }
}
