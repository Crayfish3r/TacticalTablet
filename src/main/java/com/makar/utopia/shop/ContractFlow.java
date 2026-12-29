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
    /** Return a cooldown deadline only if the actual visible offer set will change.
     * The caller supplies the same deterministic selection used by the board. */
    static <T> long nextChange(long now,long rotationEnd,java.util.Collection<Long> deadlines,
                               java.util.Set<T> current,java.util.function.LongFunction<java.util.Set<T>> project) {
        for (long at:new java.util.TreeSet<>(deadlines)) {
            if (at>now && at<rotationEnd && !current.equals(project.apply(at))) return at;
        }
        return rotationEnd;
    }
    static boolean unlocked(QuestType type,int tier) {
        return type==QuestType.EASY || type==QuestType.MEDIUM || type==QuestType.RARE && tier>=1
                || type==QuestType.HARD && tier>=2;
    }
}
