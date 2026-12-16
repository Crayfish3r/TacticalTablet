package com.makar.utopia.shop;

import java.util.List;

/** All amounts in cents. Purchases are per bundle, buyback is always per single item. */
final class SupplyPrices {
    record Offer(String id, int quantity, int price, int buyback) {
        Offer halfPrice() {
            // The wallet only supports whole cents. Pair odd-priced units at the Hill.
            return price % 2 == 0 ? new Offer(id, quantity, price / 2, buyback)
                    : new Offer(id, quantity * 2, price, buyback);
        }
    }

    static long trainerBid(String id) {
        return switch (id) {
            case "energy_drink" -> 305;
            case "monster_original" -> 350;
            case "monster_white" -> 390;
            case "monster_vr45" -> 520;
            default -> 0;
        };
    }

    static final List<Offer> MARKET_FOOD = List.of(
            new Offer("canned_salo", 1, 400, 150),
            new Offer("hardtack", 1, 75, 25),
            new Offer("energy_drink", 1, 700, 300),
            new Offer("vodka", 1, 600, 250),
            new Offer("snikers", 1, 300, 100),
            new Offer("monster_original", 1, 800, 300),
            new Offer("monster_white", 1, 900, 350),
            new Offer("monster_vr45", 1, 1200, 450),
            new Offer("baltyca_9", 1, 300, 100),
            new Offer("jack_daniels", 1, 2400, 750),
            // Contents cost $24 on the market. Sealed and unpacked buyback are equal.
            new Offer("irp", 1, 2200, 850));

    static final List<Offer> HILL_FOOD = MARKET_FOOD.stream().filter(o -> !o.id.equals("jack_daniels")).map(Offer::halfPrice).toList();

    static final List<Offer> MEDICINE = List.of(
            new Offer("israeli_bandage", 3, 300, 50),
            new Offer("sterile_gauze", 6, 150, 10),
            new Offer("sam_splint", 1, 350, 175),
            new Offer("cast_tape", 1, 200, 100),
            new Offer("dr_stitch_suture", 3, 450, 75),
            new Offer("cat7_tourniquet", 3, 300, 50),
            new Offer("nar_mfak_kit", 1, 800, 400),
            new Offer("meclizine", 1, 250, 125),
            new Offer("pfizer_ibuprofen", 1, 250, 125),
            new Offer("skin_stapler", 1, 600, 300),
            new Offer("saline_iv_500ml", 1, 400, 200));

    static long wornPrice(long fullPrice, int maxDamage, int damage) {
        if (maxDamage <= 0) return fullPrice;
        int remaining = Math.max(0, maxDamage - Math.max(0, damage));
        return fullPrice * remaining / maxDamage;
    }

    private SupplyPrices() {}
}
