package com.makar.utopia.tutorial;

/** Stable policy, no client authority and no Minecraft dependencies. */
public final class FirstImpressionRules {
    public static final int CAPITAL_DOLLARS=200;
    private FirstImpressionRules() {}
    public static int finalDollars(int sideDollars,boolean alreadyPaid) {
        if (sideDollars<0) throw new IllegalArgumentException("Negative side reward");
        return Math.addExact(sideDollars,alreadyPaid?0:CAPITAL_DOLLARS);
    }
    public static boolean rewardDue(long now,long deadline,boolean inventoryReady) {
        return inventoryReady && deadline>0 && now>=deadline;
    }
    public static boolean purchaseAllowed(boolean needsTool,boolean hill,boolean crowbar) {
        return !needsTool || hill && crowbar;
    }
}
