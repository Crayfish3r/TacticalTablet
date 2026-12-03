package com.makar.utopia.boundary;

public enum CityZone {
    OUTSIDE,
    HILL,
    PORT,
    NEUTRAL,
    TISHINA,
    CAMP,
    RED;

    public static final int TIMED_PROTECTION_MILLIS = 5 * 60 * 1000;
    public static final int PORT_PROTECTION_MILLIS = TIMED_PROTECTION_MILLIS;
    static final int NEUTRAL_PROTECTION_MILLIS = 10 * 60 * 1000;

    int gracePeriod() {
        return switch (this) {
            case PORT, TISHINA -> TIMED_PROTECTION_MILLIS;
            case NEUTRAL -> NEUTRAL_PROTECTION_MILLIS;
            default -> 0;
        };
    }

    boolean sanctuary() {
        return this == HILL || this == CAMP;
    }
}
