package com.makar.utopia.shop;

import com.makar.utopia.compat.FracturePointKevlar;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.registries.ForgeRegistries;

/** One server-side decision for quote, intake, legacy lots and presentation. */
final class TradeCondition {
    private TradeCondition() {}

    static boolean battery(net.minecraft.resources.ResourceLocation id) {
        return id!=null && (id.toString().equals("flashlightmod:battery")
                || id.toString().equals("fracturepoint:nvg_battery"));
    }

    static boolean pairIntake(ShopCatalog.Product product,ItemStack stack) {
        if (product==null || !product.paired()) return false;
        double fraction=remaining(stack);
        return fraction>=0.5 && (!battery(product.itemId()) || fraction<1);
    }

    static double remaining(ItemStack stack) {
        if (stack.isEmpty()) return -1;
        var id=ForgeRegistries.ITEMS.getKey(stack.getItem());
        if (FracturePointKevlar.plate(id)) return FracturePointKevlar.remaining(stack);
        int maximum=stack.getMaxDamage();
        double fraction=maximum>0?Math.max(0,Math.min(1,(maximum-(double)stack.getDamageValue())/maximum)):1;
        // An unknown charge is not a discharged battery. Never guess third-party NBT.
        if (battery(id)) {
            var energy=stack.getCapability(ForgeCapabilities.ENERGY).resolve();
            if (energy.isPresent()) {
                var storage=energy.get();
                int capacity=storage.getMaxEnergyStored(), stored=storage.getEnergyStored();
                if (capacity<=0 || stored<0 || stored>capacity) return -1;
                return Math.min(fraction,stored/(double)capacity);
            }
            if (maximum<=0) return -1;
        }
        return fraction;
    }

    /** Charge only newly created retail stock; never modify a player-supplied stack. */
    static boolean prepareNew(ItemStack stack) {
        if (!battery(ForgeRegistries.ITEMS.getKey(stack.getItem()))) return true;
        var energy=stack.getCapability(ForgeCapabilities.ENERGY).resolve();
        if (energy.isPresent()) {
            var storage=energy.get();
            int capacity=storage.getMaxEnergyStored();
            if (capacity>0 && storage.getEnergyStored()<capacity && storage.canReceive())
                storage.receiveEnergy(capacity-Math.max(0,storage.getEnergyStored()),false);
        }
        // Do not put empty or unverified batteries in the regular retail catalogue either.
        return remaining(stack)>=1;
    }

    private static boolean armor(ShopCatalog.Product product,ItemStack stack) {
        if (stack.getItem() instanceof ArmorItem) return true;
        String namespace=product.itemId().getNamespace(), path=product.itemId().getPath();
        if (!namespace.equals("packengine") && !namespace.equals("fracturepoint")) return false;
        // Fracture Point pack items may not derive from vanilla ArmorItem.
        return path.matches(".*(?:helmet|chestplate|leggings|boots|uniform|vest|shoulderpads|balaclava)(?:_.*)?");
    }

    static boolean exact(ShopCatalog.Product product,ItemStack stack) {
        if (product==null || stack.isEmpty() || product.buybackOnly() || product.paired() || UsedItems.bound(stack)) return false;
        double fraction=remaining(stack);
        if (fraction<0.5) return false;
        if (product.category()==ShopMenu.Category.WEAPONS) return ShopCatalog.attachmentStatus(product,stack)>0;
        return fraction<1 && armor(product,stack);
    }

    static boolean recycleOnly(ShopCatalog.Product product,ItemStack stack) {
        if (product==null || stack.isEmpty()) return false;
        double fraction=remaining(stack);
        if (fraction<0) return false; // unknown/invalid plate condition is not a valid quote
        if (fraction<0.5) return true;
        // Do not regenerate partly consumed items as fresh stock. Paired items have their own process.
        return fraction<1 && !product.paired() && !exact(product,stack);
    }

    static long bid(ShopCatalog.Product product,ItemStack stack) {
        long base=product.sellCents();
        if (base<=0) return 0;
        double fraction=remaining(stack);
        if (fraction<0) return 0;
        if (fraction<0.5) return Math.max(1,base/10);
        if (product.plate()) return FracturePointKevlar.sellPrice(stack,base);
        return Math.max(1,(long)(base*fraction));
    }
}
