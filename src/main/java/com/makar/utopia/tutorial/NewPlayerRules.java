package com.makar.utopia.tutorial;

/** Policy only: no Forge objects, timers, rewards or client-supplied progress. */
public final class NewPlayerRules {
    private NewPlayerRules() {}
    public enum Status { UNKNOWN, TRAINING, COMPLETE }
    public static final float NPC_DAMAGE_MULTIPLIER=0.10f;

    public static Status status(boolean validJournal, boolean newStory, StoryRules.Phase phase,
                                boolean legacyFinished) {
        if (!validJournal) return Status.UNKNOWN;
        if (!newStory) return legacyFinished?Status.COMPLETE:Status.TRAINING;
        if (phase==null || !phase.persisted()) return Status.UNKNOWN;
        // Phase.active() intentionally excludes INTRO for the old field-scene lifecycle.
        return phase==StoryRules.Phase.DONE?Status.COMPLETE:Status.TRAINING;
    }
    public static boolean pvpBlocked(boolean attackerProtected,boolean victimProtected) {
        return attackerProtected || victimProtected;
    }
    public static float npcDamage(float amount,boolean protectedPlayer) {
        return protectedPlayer?amount*NPC_DAMAGE_MULTIPLIER:amount;
    }
    public static boolean canMergeIncidentOrigins(java.util.UUID first,java.util.UUID second) {
        return java.util.Objects.equals(first,second);
    }
    public static int chapter(StoryRules.Phase phase) {
        return switch(phase) {
            case LEGACY -> 0;
            case INTRO -> 1;
            case PORT_WAIT,PORT_FALLING,PORT_READY,PORT_OPEN,RETURN -> 2;
            case ROUTE,PARCEL -> 3;
            case TRAIN -> 4;
            case RADIO,WHISKEY_READY,WHISKEY_OPEN -> 5;
            case CHOICE -> 6;
            case DONE -> 7;
        };
    }
}
