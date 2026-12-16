package com.makar.utopia.crate;

import com.makar.utopia.boundary.MapDistrict;
import com.makar.utopia.boundary.Polygon;
import com.makar.utopia.network.MapNetwork;
import net.minecraftforge.common.ForgeConfigSpec;

public final class CrateDropConfig {
    public static final ForgeConfigSpec SPEC;
    static final ForgeConfigSpec.IntValue DEATH_LIFETIME_MINUTES;

    static {
        var builder = new ForgeConfigSpec.Builder();
        builder.comment("Capacity counts closed crates and reserved crates in flight. Zero disables drops.")
                .push("limits");
        for (Zone zone : Zone.values()) {
            zone.limit = builder.defineInRange(zone.id, zone.defaultLimit, 0, Integer.MAX_VALUE);
        }
        builder.pop();
        builder.push("deathCrates");
        DEATH_LIFETIME_MINUTES=builder.comment("Non-empty death crate lifetime in server game minutes. "
                        +"0 disables this limit. Empty crates still disappear after three minutes.")
                .defineInRange("maxLifetimeMinutes",60,0,Integer.MAX_VALUE);
        builder.pop();
        SPEC = builder.build();
    }

    private CrateDropConfig() { }

    enum Zone {
        PORT("port", null, 15, LimitedQuota.NONE),
        TISHINA(MapDistrict.TISHINA.id(), MapDistrict.TISHINA, 30, LimitedQuota.NONE),
        PIER(MapDistrict.PIER.id(), MapDistrict.PIER, 5, LimitedQuota.PIER),
        FACTORY(MapDistrict.FACTORY.id(), MapDistrict.FACTORY, 10, LimitedQuota.FACTORY);

        final String id;
        final LimitedQuota limited;
        private final MapDistrict district;
        private final int defaultLimit;
        private ForgeConfigSpec.IntValue limit;

        Zone(String id, MapDistrict district, int defaultLimit, LimitedQuota limited) {
            this.id = id;
            this.district = district;
            this.defaultLimit = defaultLimit;
            this.limited = limited;
        }

        int limit() {
            return limit.get();
        }

        Polygon polygon(MapNetwork.Geometry geometry) {
            return district == null ? geometry.port() : geometry.districts().get(district);
        }

        static Zone byId(String id) {
            for (Zone zone : values()) {
                if (zone.id.equals(id)) return zone;
            }
            return null;
        }
    }
}
