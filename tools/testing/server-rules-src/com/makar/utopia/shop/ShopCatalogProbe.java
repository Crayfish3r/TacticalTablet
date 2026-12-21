package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.compat.FracturePointKevlar;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.List;

public final class ShopCatalogProbe {
    private ShopCatalogProbe() { }

    public static void verify() {
        UsedItemsProbe.verify();
        boolean tacz = ModList.get().isLoaded("tacz");
        boolean fracturePoint = ModList.get().isLoaded("fracturepoint");
        List<ShopCatalog.Product> purchases = ShopCatalog.purchases();
        check(purchases.size() <= UsedStock.FIRST_ID, "catalog fits network limit");
        var medicines = ShopCatalog.purchases(Shop.Station.MEDICAL);
        if (ModList.get().isLoaded("moderndamage")) {
            check(medicines.stream().map(ShopCatalog.Product::quantity).toList()
                    .equals(List.of(3, 6, 1, 1, 3, 3, 1, 1, 1, 1, 1)), "medic bundle sizes");
            for (var medicine : medicines) {
                var stack = medicine.newStack();
                check(medicine.itemId().getNamespace().equals("moderndamage") && medicine.buyCents() > 0
                        && stack.getCount() == medicine.quantity() && !stack.isDamaged()
                        && ShopCatalog.quote(stack) == null && ShopCatalog.quote(Shop.Station.MARKET, stack) == null,
                        "fresh medical bundle accepted only by medic");
                var price = ShopCatalog.quote(Shop.Station.MEDICAL, stack);
                check(price != null && price.cents() == medicine.sellCents() && price.cents() > 0,
                        "medic quotes per unit");
                if (stack.getMaxDamage() > 0) {
                    stack.setDamageValue(1);
                    check(ShopCatalog.quote(Shop.Station.MEDICAL, stack).cents() < price.cents()
                            && ShopCatalog.icon(Shop.Station.MEDICAL, stack).getDamageValue() == 1,
                            "wear reduces the quote and survives icon sanitization");
                }
            }
        } else check(medicines.isEmpty(), "no unknown medicine sold without MDC");
        var market = ShopCatalog.purchases(Shop.Station.MARKET);
        check(market.size() <= 256 && market.stream().filter(p -> p.category() == ShopMenu.Category.FOOD).count() == SupplyPrices.MARKET_FOOD.size(),
                "all market foods fit network limit");
        check(ShopCatalog.quote(Shop.Station.MEDICAL, new ItemStack(Items.GUNPOWDER)) == null,
                "medic refuses non-medical items");
        for (var food : SupplyPrices.HILL_FOOD) {
            var stack = stack("utopia:" + food.id());
            checkOffer(purchases, stack, food.price());
            checkOffer(market, stack, food.price() * 2L / food.quantity());
            checkSale(stack, food.buyback());
            check(ShopCatalog.quote(Shop.Station.MEDICAL, stack) == null, "medic refuses food");
            check(purchases.stream().anyMatch(p -> p.newStack().is(stack.getItem())
                    && p.newStack().getCount() == food.quantity()), "Hill food bundle size");
        }
        check(QuestItem.cargo("beyond").is(QuestItem.WAREHOUSE_INVOICE.item())
                && QuestItem.cargo("missing").is(QuestItem.COURIER_TAG.item())
                && QuestItem.cargo("ties").is(QuestItem.SEALED_ENVELOPE.item())
                && QuestItem.cargo("custom").is(Utopia.CONTRACT_CARGO.get()), "quest item compatibility");
        checkSale(new ItemStack(Items.GUNPOWDER), 10);
        check(purchases.stream().noneMatch(p -> p.newStack().is(Items.GUNPOWDER)), "gunpowder is sell-only");
        checkGear(purchases, "utopia:crowbar", 500, 300);
        if (tacz) {
            checkAmmo(purchases, "9mm", 900, 16);
            checkAmmo(purchases, "792x57", 800, 32);
            checkAmmo(purchases, "45acp", 1100, 22);
            checkAmmo(purchases, "22wmr", 800, 14);
            checkAmmo(purchases, "762x39", 2400, 42);
            ItemStack aa12 = stack("tacz:modern_kinetic_gun");
            aa12.getOrCreateTag().putString("GunId", "tacz:aa12");
            aa12.getOrCreateTag().putString("GunFireMode", "SEMI");
            aa12.getOrCreateTag().putInt("GunCurrentAmmoCount", 3);
            aa12.getOrCreateTag().putBoolean("HasBulletInBarrel", true);
            checkSale(aa12, 4800);
            aa12.getOrCreateTag().putString("GunFireMode", "AUTO");
            checkSale(aa12, 4800);
            checkOffer(purchases, aa12, 0);
            check(!ShopCatalog.icon(aa12).isEmpty(), "looted AA-12 has a sell icon");
            var scar = market.stream().filter(p -> p.variant().equals("tacz:scar_l")).findFirst().orElseThrow().newStack();
            var scarTag = scar.getOrCreateTag();
            check(scarTag.getInt("GunCurrentAmmoCount") == 30 && scarTag.getBoolean("HasBulletInBarrel")
                    && scarTag.getCompound("AttachmentGRIP").getCompound("tag").getBoolean("VirtualOemAttachment"),
                    "SCAR retains the supplied loaded state and stock attachments");
            checkSale(scar, 10800);
            for (var product:java.util.stream.Stream.concat(purchases.stream(),market.stream()).toList()) {
                if (product.category()!=ShopMenu.Category.WEAPONS || !product.addition()) continue;
                var gun=product.newStack();
                var tag=gun.getTag();
                check(tag!=null && tag.getInt("GunCurrentAmmoCount")==0 && !tag.getBoolean("HasBulletInBarrel")
                        && ShopCatalog.quote(gun).restriction()==ShopMenu.Result.NONE,"empty and factory-only "+product.variant());
            }
            check(market.stream().filter(p -> p.category() == ShopMenu.Category.AMMO).count() == 11,
                    "market ammo has its own tab");
        } else {
            check(purchases.stream().noneMatch(p -> p.category() == ShopMenu.Category.AMMO), "no unloaded TaCZ offers");
        }
        if (fracturePoint) {
            checkGear(purchases, "fracturepoint:woven_kevlar", 0, 550);
            checkGear(purchases, FracturePointKevlar.ITEM.toString(), 3200, 1600);
            checkGear(purchases, "packengine:fracturepoint_propital", 2200, 1000);
            checkGear(purchases, "packengine:fracturepoint_cure", 3000, 1400);
            checkGear(purchases, "packengine:fracturepoint_ratnik_6sh72", 4500, 2375);
            ItemStack worn = stack(FracturePointKevlar.ITEM.toString());
            FracturePointKevlar.addWear(worn, RandomSource.create(5));
            check(ShopCatalog.quote(worn).restriction()==ShopMenu.Result.NO_VALUE, "low durability plate refused");
            check(ItemStack.isSameItemSameTags(worn, ShopCatalog.icon(worn)), "plate icon keeps native wear");
            check(market.stream().filter(p -> p.category() == ShopMenu.Category.ATTACHMENTS
                    && p.itemId().getPath().contains("_plate_level_")).count() == 2, "market plates are in Attachments");
        } else {
            check(purchases.stream().noneMatch(p -> p.itemId().getNamespace().equals("packengine")), "no unloaded gear offers");
        }
        Utopia.LOGGER.info("SHOP_CATALOG_PROBE PASSED offers={} tacz={} fracturepoint={}",
                purchases.size(), tacz, fracturePoint);
    }

    public static void verifyLootSale(ItemStack stack) {
        var quote = ShopCatalog.quote(stack);
        if (stack.is(ForgeRegistries.ITEMS.getValue(FracturePointKevlar.ITEM)) && FracturePointKevlar.sellPrice(stack,1600)==0) {
            check(quote!=null && quote.restriction()==ShopMenu.Result.NO_VALUE,"worn crate plate rejected");
            return;
        }
        check(quote != null && quote.restriction() == ShopMenu.Result.NONE && quote.cents() > 0,
                "sale available for crate loot " + stack);
    }

    private static void checkAmmo(List<ShopCatalog.Product> purchases, String caliber, long buy, long sell) {
        ItemStack stack = stack("tacz:ammo");
        stack.getOrCreateTag().putString("AmmoId", "tacz:" + caliber);
        checkOffer(purchases, stack, buy);
        checkSale(stack, sell);
    }

    private static void checkGear(List<ShopCatalog.Product> purchases, String item, long buy, long sell) {
        ItemStack stack = stack(item);
        checkOffer(purchases, stack, buy);
        checkSale(stack, sell);
    }

    private static void checkOffer(List<ShopCatalog.Product> purchases, ItemStack stack, long cents) {
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        var offer = purchases.stream().filter(p -> p.matches(stack, id)).findFirst();
        check(cents == 0 ? offer.isEmpty() : offer.isPresent() && offer.get().buyCents() == cents,
                "buy price for " + stack);
    }

    private static long checkSale(ItemStack stack, long cents) {
        var quote = ShopCatalog.quote(stack);
        check(quote != null && quote.restriction() == ShopMenu.Result.NONE && quote.cents() == cents,
                "sell price for " + stack);
        return quote.cents();
    }

    private static ItemStack stack(String id) {
        var item = ForgeRegistries.ITEMS.getValue(ResourceLocation.tryParse(id));
        check(item != null && item != Items.AIR, "registered item " + id);
        return new ItemStack(item);
    }

    private static void check(boolean passed, String scenario) {
        if (!passed) throw new AssertionError(scenario);
    }
}
