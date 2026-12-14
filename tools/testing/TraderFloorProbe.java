package com.makar.utopia.shop;

public final class TraderFloorProbe {
    public static void main(String[] args) {
        expect(TraderFloor.find(63, 3, y -> y == 65).orElseThrow() == 65,
                "Market column has solid blocks at Y=63 and Y=64, with air at Y=65 and Y=66");
        expect(TraderFloor.find(63, 3, y -> y == 63 || y == 65).orElseThrow() == 63,
                "Keep the configured height if the trader fits");
        expect(TraderFloor.find(63, 3, y -> y == 62 || y == 65).orElseThrow() == 62,
                "Use the nearest clear floor on either side of the anchor");
        expect(TraderFloor.find(63, 3, y -> y == 67).isEmpty(), "Bound the search");
        expect(TraderFloor.find(85, 0, y -> y == 86).isEmpty(), "Fixed stations keep their height");
        System.out.println("TRADER_FLOOR_PROBE PASSED");
    }

    private static void expect(boolean accepted, String scenario) {
        if (!accepted) throw new AssertionError(scenario);
    }
}
