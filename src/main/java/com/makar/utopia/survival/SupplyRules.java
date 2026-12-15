package com.makar.utopia.survival;

import java.util.UUID;

public final class SupplyRules {
    private SupplyRules() {}

    public enum Alcohol { VODKA, BEER, WHISKEY }
    public record Dose(long[] times, int nauseaSeconds, boolean poison, boolean fatal) {}

    /** Only the three most recent previous doses can affect the next drink. */
    public static Dose drink(Alcohol type,long[] previous,long now) {
        long[] times=new long[4];
        int count=0;
        for (int i=Math.max(0,previous.length-3);i<previous.length;i++) {
            long t=previous[i];
            if (t>=0 && t<=now && now-t<600_000L) times[count++]=t;
        }
        times[count++]=now;
        boolean fatal=type==Alcohol.VODKA && count==4 && now-times[0]<90_000L;
        boolean poison=!fatal && (type==Alcohol.VODKA && count>=3 || type==Alcohol.WHISKEY && count>=4);
        int nausea=switch (type) {
            case BEER -> count>=3?10:0;
            case VODKA, WHISKEY -> count>=2?15:0;
        };
        return new Dose(java.util.Arrays.copyOf(times,count),nausea,poison,fatal);
    }

    public enum Bonus {
        BEER("Балтика 9"), BAR("Snickers"), ORIGINAL("Monster Original"),
        WHITE("Monster White"), VR45("Monster VR45"), WHISKEY("Jack Daniel’s");

        public final String title;
        Bonus(String title) { this.title=title; }
    }

    public enum Source {
        CRATE(4), INCIDENT(12), LIMITED(25), QUEST(60);
        private final int chance;
        Source(int chance) { this.chance=chance; }
        public boolean awards(int roll) { return roll>=0 && roll<chance; }
    }

    public static Bonus food(int roll) {
        if (roll<0 || roll>=100) throw new IllegalArgumentException("Invalid bonus roll");
        if (roll<40) return Bonus.BEER;
        return Bonus.values()[1+(roll-40)/12];
    }

    /** Stable for the whole offer, including retries with a full inventory. */
    public static Bonus quest(UUID player,String job,long cycle) {
        var random=new java.util.Random(player.getLeastSignificantBits() ^ player.getMostSignificantBits()
                ^ (job.hashCode()*0x9E3779B97F4A7C15L) ^ cycle*0xBF58476D1CE4E5B9L);
        return Source.QUEST.awards(random.nextInt(100))?food(random.nextInt(100)):null;
    }
}
