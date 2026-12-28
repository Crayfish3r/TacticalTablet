package com.makar.utopia.shop;

/** Wall-clock refill policy; the completed rotation receipt remains the repeat guard. */
final class ContractFlow {
    static final long REFILL_MS=12*60_000L;
    private ContractFlow() {}

    static long readyAt(long completedAt,long now,long rotationEnd) {
        // Pre-update completion receipts have no timestamp; their slots may refill immediately.
        if (completedAt<=0) return now;
        long ready=completedAt>Long.MAX_VALUE-REFILL_MS?Long.MAX_VALUE:completedAt+REFILL_MS;
        return Math.min(rotationEnd,ready);
    }
    static boolean retired(boolean completed,long completedAt,long now,long rotationEnd) {
        return completed && readyAt(completedAt,now,rotationEnd)<=now;
    }
    static boolean unlocked(QuestType type,int tier) {
        return type==QuestType.EASY || type==QuestType.MEDIUM || type==QuestType.RARE && tier>=1
                || type==QuestType.HARD && tier>=2;
    }
}
