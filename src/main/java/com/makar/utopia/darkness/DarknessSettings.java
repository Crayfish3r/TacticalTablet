package com.makar.utopia.darkness;

import net.minecraft.network.FriendlyByteBuf;

/** Immutable server snapshot. No client-side defaults are applied before the first sync. */
public record DarknessSettings(boolean enabled, double darkness, double fullLight, boolean respectNightVision) {
    public static final DarknessSettings DEFAULTS = new DarknessSettings(true, 0.90, 10.5, true);

    public DarknessSettings {
        if (!Double.isFinite(darkness) || darkness < 0 || darkness > 1
                || !Double.isFinite(fullLight) || fullLight < 1 || fullLight > 15) {
            throw new IllegalArgumentException("Invalid Darkness parameters");
        }
    }

    public void encode(FriendlyByteBuf buffer) {
        buffer.writeByte((enabled ? 1 : 0) | (respectNightVision ? 2 : 0));
        buffer.writeDouble(darkness);
        buffer.writeDouble(fullLight);
    }

    public static DarknessSettings decode(FriendlyByteBuf buffer) {
        if (buffer.readableBytes() != 17) throw new IllegalArgumentException("Invalid Darkness payload size");
        int flags = buffer.readUnsignedByte();
        if ((flags & ~3) != 0) throw new IllegalArgumentException("Invalid Darkness flags");
        return new DarknessSettings((flags & 1) != 0, buffer.readDouble(), buffer.readDouble(), (flags & 2) != 0);
    }
}
