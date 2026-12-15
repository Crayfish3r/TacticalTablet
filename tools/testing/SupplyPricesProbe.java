package com.makar.utopia.shop;

import java.util.List;

public final class SupplyPricesProbe {
    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    private static SupplyPrices.Offer find(List<SupplyPrices.Offer> offers, String id) {
        return offers.stream().filter(o -> o.id().equals(id)).findFirst().orElseThrow();
    }

    public static void main(String[] args) {
        var hill = SupplyPrices.HILL_FOOD;
        var market = SupplyPrices.MARKET_FOOD;
        var meds = SupplyPrices.MEDICINE;
        check(market.stream().map(SupplyPrices.Offer::price).toList().equals(List.of(400,75,700,600,300,800,900,1200,300,2400,2200)),
                "market prices");
        check(meds.stream().map(SupplyPrices.Offer::buyback).toList()
                .equals(List.of(50,10,175,100,75,50,400,125,125,300,200)), "medic per-unit buyback");
        for (var o : hill) {
            var other = find(market,o.id());
            check(o.price()*2 == other.price()*o.quantity() && o.buyback()==other.buyback(),o.id());
        }
        check(find(hill,"hardtack").quantity()==2 && find(hill,"hardtack").price()==75,"exact biscuit price");
        for (int rep : ContractBook.THRESHOLDS) {
            for (var offers : List.of(hill,market,meds)) {
                for (var o : offers) check(ContractBook.price(o.price(),rep) > o.quantity()*o.buyback(),
                        "buyback arbitrage " + o.id());
                if (offers == meds) continue;
                var can = find(offers,"canned_salo");
                var biscuit = find(offers,"hardtack");
                var ration = find(offers,"irp");
                long parts = 3*ContractBook.price(can.price(),rep)
                        + (16/biscuit.quantity())*ContractBook.price(biscuit.price(),rep);
                check(ContractBook.price(ration.price(),rep) < parts, "ration cheaper than parts");
                check(ration.buyback()==3*can.buyback()+16*biscuit.buyback(), "equal sealed and unpacked buyback");
            }
        }
        check(SupplyPrices.wornPrice(175,3,1)==116 && SupplyPrices.wornPrice(300,10,5)==150
                && SupplyPrices.wornPrice(125,12,11)==10 && SupplyPrices.wornPrice(400,10,10)==0
                && SupplyPrices.wornPrice(400,10,-1)==400 && SupplyPrices.wornPrice(50,0,0)==50,"wear");
        System.out.println("SUPPLY_PRICES_PROBE PASSED");
    }
}
