package com.makar.utopia.crate;

import java.util.function.IntSupplier;

/** Counts include the reservations of drops that have not yet landed. */
enum LimitedQuota {
    NONE(0, 0), PIER(1, 2), FACTORY(2, 4);

    private final int minimum;
    private final int maximum;

    LimitedQuota(int minimum, int maximum) {
        this.minimum = minimum;
        this.maximum = maximum;
    }

    boolean choose(long limited, IntSupplier rollPercent) {
        if (limited >= maximum) return false;
        return limited < minimum || rollPercent.getAsInt() < 15;
    }

    boolean canLand(long limitedIncludingThisFlight) {
        return limitedIncludingThisFlight <= maximum;
    }
}
