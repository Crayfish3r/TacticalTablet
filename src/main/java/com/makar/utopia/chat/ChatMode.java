package com.makar.utopia.chat;

/** A missing, stale or unrecognized intent always means LOCAL. */
public enum ChatMode {
    LOCAL, GLOBAL;

    public static final double LOCAL_RADIUS = 15.0;

    public boolean permits(boolean sameDimension, double distanceSquared) {
        return this == GLOBAL || sameDimension && Double.isFinite(distanceSquared)
                && distanceSquared >= 0.0 && distanceSquared <= LOCAL_RADIUS * LOCAL_RADIUS;
    }
}
