package com.makar.utopia.shop;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Server-thread price bounds. Rebuilt from the actual catalogues at market startup. */
final class PriceGuard {
    private static final Map<String,Long> CAPS=new HashMap<>();
    private static final Map<String,Long> MAX_BIDS=new HashMap<>();
    private static EconomyMath.Rates rates=EconomyMath.DEFAULT;
    private static int resaleMarkup=80;
    private static long maxAmmoBid;
    private PriceGuard() {}

    private static String sku(ShopCatalog.Product p) { return p.itemId()+"/"+p.variant(); }
    private static String sku(String item) { return item+"/"; }
    static void clear() { CAPS.clear(); MAX_BIDS.clear(); maxAmmoBid=0; }
    static void rebuild(Map<Shop.Station,List<ShopCatalog.Product>> catalogs,EconomyMath.Rates configured,int markup) {
        clear(); rates=configured; resaleMarkup=markup;
        for (var entry:catalogs.entrySet()) for (var product:entry.getValue()) {
            if (product.buyCents()<=0 || Safes.product(product)) continue;
            long ask=EconomyMath.ask(product.buyCents(),2,1,ContractBook.discount(1000),rates);
            long cap=EconomyMath.cap(ask,product.quantity(),rates);
            CAPS.merge(sku(product),cap,Math::min);
        }
        // One IRP yields three cans and sixteen crackers. Allocate its safe liquidation value
        // in the original 450:400 proportion, rounding down per item.
        Long ration=CAPS.get(sku("utopia:irp"));
        if (ration!=null) {
            CAPS.merge(sku("utopia:canned_salo"),ration*150/850,Math::min);
            CAPS.merge(sku("utopia:hardtack"),ration*25/850,Math::min);
        }
        for (var station:Shop.Station.values()) for (var product:ShopCatalog.accepted(station)) {
            long bound=Math.max(0,product.sellCents());
            if (bound>0 && !product.buybackOnly() && !Market.tag(product))
                bound=EconomyMath.bid(bound,0,1,rates);
            MAX_BIDS.merge(sku(product),limit(product,bound),Math::max);
            if (product.category()==ShopMenu.Category.AMMO) maxAmmoBid=Math.max(maxAmmoBid,limit(product,bound));
        }
    }
    static long ammoLiquidationBound(net.minecraft.world.item.ItemStack stack) {
        var tag=stack.getTag();
        if (tag==null) return 0;
        long rounds=Math.max(0,tag.getInt("GunCurrentAmmoCount"))+(tag.getBoolean("HasBulletInBarrel")?1L:0L);
        return Math.multiplyExact(rounds,maxAmmoBid);
    }
    static long limit(ShopCatalog.Product product,long bid) {
        return Math.max(0,Math.min(bid,CAPS.getOrDefault(sku(product),Long.MAX_VALUE)));
    }
    static long trainer(String item,long bid) {
        return Math.max(0,Math.min(bid,CAPS.getOrDefault(sku("utopia:"+item),Long.MAX_VALUE)));
    }
    static long maxBid(ShopCatalog.Product product) {
        return MAX_BIDS.getOrDefault(sku(product),limit(product,Math.max(0,product.sellCents())));
    }
    static long attachmentBid(ShopCatalog.Product part) { return limit(part,part.sellCents()); }
    static long attachmentAsk(ShopCatalog.Product part) {
        // Found-only components retain the same resale basis as other player-stock goods.
        long base=part.buyCents()>0?part.buyCents()/part.quantity():Math.max(1,(part.sellCents()*(100L+resaleMarkup)+99)/100);
        return Math.max(base,UsedStock.minimumPrice(maxBid(part),rates.spread()));
    }
}
