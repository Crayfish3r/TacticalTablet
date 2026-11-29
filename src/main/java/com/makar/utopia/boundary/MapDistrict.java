package com.makar.utopia.boundary;

/** The identifiers used in the server configuration and map snapshots. */
public enum MapDistrict {
    CAMP("camp", 0xff79d7fa),
    TISHINA("tishina", 0xffffedab),
    PIER("pier", 0xfff67878),
    FACTORY("factory", 0xfff67878),
    BLACK_MARKET("black_market", 0xffcd9bfa);

    private final String id;
    private final int color;

    MapDistrict(String id, int color) {
        this.id = id;
        this.color = color;
    }

    public String id() { return id; }
    public int color() { return color; }

    public static MapDistrict fromId(String id) {
        for (MapDistrict district : values()) {
            if (district.id.equals(id)) return district;
        }
        throw new IllegalArgumentException("Unknown map district: " + id);
    }
}
