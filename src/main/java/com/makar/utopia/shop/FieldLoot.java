package com.makar.utopia.shop;

import com.google.gson.JsonParser;
import com.makar.utopia.Utopia;
import com.makar.utopia.survival.Supplies;
import net.minecraft.nbt.TagParser;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

public final class FieldLoot {
    private static final Map<String,List<ItemStack>> pools=new HashMap<>();
    private FieldLoot() {}

    static void load() {
        pools.clear();
        try (var stream=Utopia.class.getResourceAsStream("/defaults/utopia/field-stock.json");
             var reader=new InputStreamReader(Objects.requireNonNull(stream),StandardCharsets.UTF_8)) {
            var raw=JsonParser.parseReader(reader).getAsJsonObject();
            for (var key:List.of("hill","market","doc","field","rare")) {
                var pool=new ArrayList<ItemStack>();
                for (var entry:raw.getAsJsonArray(key)) {
                    var tag=TagParser.parseTag(entry.getAsString());
                    var id=ResourceLocation.tryParse(tag.getString("id"));
                    if (id==null || !ForgeRegistries.ITEMS.containsKey(id)) continue;
                    var item=ItemStack.of(tag);
                    if (!item.isEmpty()) pool.add(item);
                }
                pools.put(key,pool);
            }
        } catch (Exception ex) { throw new IllegalStateException("Invalid field-stock.json",ex); }
    }

    static ItemStack preset(ShopCatalog.Product product) {
        if (product.category()!=ShopMenu.Category.WEAPONS) return ItemStack.EMPTY;
        for (var item:pools.getOrDefault("hill",List.of())) {
            if (product.matches(item,ForgeRegistries.ITEMS.getKey(item.getItem()))) return item.copy();
        }
        return ItemStack.EMPTY;
    }

    public static List<ItemStack> roll(RandomSource random,boolean limited) {
        var rewards=new ArrayList<ItemStack>();
        var pool=pools.get("field");
        var rare=pools.get("rare");
        if (!rare.isEmpty() && random.nextInt(100)<(limited?7:3)) pool=rare;
        if (!pool.isEmpty()) rewards.add(pool.get(random.nextInt(pool.size())).copy());
        else rewards.add(new ItemStack(Supplies.IRP.get()));
        var med=pools.get("doc");
        if (!med.isEmpty()) rewards.add(med.get(random.nextInt(med.size())).copy());
        else rewards.add(new ItemStack(Supplies.ENERGY_DRINK.get(),2));
        if (limited) rewards.add(new ItemStack(Supplies.CANNED_SALO.get(),2));
        else rewards.add(new ItemStack(QuestItem.MASTER_KEY.item()));
        rewards.forEach(Contracts::markFound);
        return rewards;
    }
}
