package com.makar.utopia.boundary;

public enum CityZone {
    OUTSIDE,
    HILL,
    PORT,
    NEUTRAL,
    TISHINA;

    public static final int TIMED_PROTECTION_MILLIS = 5 * 60 * 1000;
    public static final int PORT_PROTECTION_MILLIS = TIMED_PROTECTION_MILLIS;
}
