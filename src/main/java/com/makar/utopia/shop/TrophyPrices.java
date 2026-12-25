package com.makar.utopia.shop;

import java.util.Set;

/** Fixed payouts; trophies do not enter stock or dynamic pricing. */
final class TrophyPrices {
    static final long BANDIT=1500, PIER=2000, FACTORY=2500;
    static final Set<String> IDS=Set.of("raider_tag","north_tag","looter_tag","pier_guard_tag","factory_guard_tag");
    private TrophyPrices() {}
}
