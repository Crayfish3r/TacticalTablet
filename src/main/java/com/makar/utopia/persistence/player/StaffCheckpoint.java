package com.makar.utopia.persistence.player;

import java.util.Objects;
import java.util.UUID;

/** Detached and bounded recovery marker in the existing profile journal. No inventory rollback. */
public record StaffCheckpoint(UUID token, UUID owner, UUID target, String dimension,
                              double x, double y, double z, float yaw, float pitch, String mode) {
    public static final String KEY = "utopiaStaffWatchV1";
    private static final UUID ZERO = new UUID(0, 0);
    public StaffCheckpoint {
        Objects.requireNonNull(token); Objects.requireNonNull(owner); Objects.requireNonNull(target);
        if (token.equals(ZERO) || owner.equals(ZERO) || target.equals(ZERO) || owner.equals(target)
                || dimension == null || dimension.length() > 128 || !dimension.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")
                || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                || Math.abs(x) > 30_000_000 || Math.abs(z) > 30_000_000 || Math.abs(y) > 4096
                || !Float.isFinite(yaw) || !Float.isFinite(pitch) || Math.abs(pitch) > 90
                || !("survival".equals(mode) || "adventure".equals(mode)))
            throw new IllegalArgumentException("Invalid staff return checkpoint");
    }
    public String encode() {
        return token + "|" + owner + "|" + target + "|" + dimension + "|" + x + "|" + y + "|" + z
                + "|" + yaw + "|" + pitch + "|" + mode;
    }
    public static StaffCheckpoint decode(String encoded) {
        if (encoded == null || encoded.length() > 512) throw new IllegalArgumentException("Invalid staff checkpoint size");
        var a = encoded.split("\\|", -1);
        if (a.length != 10) throw new IllegalArgumentException("Invalid staff checkpoint fields");
        var value = new StaffCheckpoint(UUID.fromString(a[0]), UUID.fromString(a[1]), UUID.fromString(a[2]), a[3],
                Double.parseDouble(a[4]), Double.parseDouble(a[5]), Double.parseDouble(a[6]),
                Float.parseFloat(a[7]), Float.parseFloat(a[8]), a[9]);
        if (!value.encode().equals(encoded)) throw new IllegalArgumentException("Noncanonical staff checkpoint");
        return value;
    }
}
