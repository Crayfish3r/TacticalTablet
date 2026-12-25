package com.makar.utopia.shop;

import com.google.gson.JsonParser;
import com.makar.utopia.Utopia;
import com.makar.utopia.survival.SupplyRules;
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
                if (key.equals("rare")) {
                    for (String id:TradeBalance.LOOT_ONLY.stream().sorted().toList()) {
                        var item=ForgeRegistries.ITEMS.getValue(ResourceLocation.tryParse(id));
                        if (item!=null && item!=net.minecraft.world.item.Items.AIR) pool.add(new ItemStack(item));
                    }
                }
                pools.put(key,pool);
            }
        } catch (Exception ex) { throw new IllegalStateException("Invalid field-stock.json",ex); }
    }

    public static List<ItemStack> incident(Shop.Station station,RandomSource random) {
        var items=new ArrayList<ItemStack>();
        var food=Supplies.loot(random,SupplyRules.Source.INCIDENT);
        if (!food.isEmpty()) items.add(food);
        var meds=pools.get("doc");
        var gear=pools.get("field");
        if (station==Shop.Station.MEDICAL && !meds.isEmpty()) {
            for (int i=0;i<2;i++) items.add(meds.get(random.nextInt(meds.size())).copy());
        } else {
            if (station==Shop.Station.HILL) items.add(new ItemStack(Supplies.IRP.get()));
            if (!gear.isEmpty() && random.nextInt(100)<(station==Shop.Station.HILL?25:15))
                items.add(gear.get(random.nextInt(gear.size())).copy());
            else if (!meds.isEmpty()) items.add(meds.get(random.nextInt(meds.size())).copy());
        }
        items.forEach(Contracts::markFound);
        return items;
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
        var rare=new ArrayList<>(pools.get("rare"));
        // Rare weapons remain obtainable without using respawning NPCs as shops.
        for (var product:ShopCatalog.accepted(Shop.Station.HILL)) {
            if (!Set.of("tacz:aa12","tacz:m16a4").contains(product.variant())) continue;
            var stack=product.newStack();
            if (!stack.isEmpty()) rare.add(stack);
        }
        if (!rare.isEmpty() && random.nextInt(100)<(limited?7:3)) pool=rare;
        if (!pool.isEmpty()) rewards.add(pool.get(random.nextInt(pool.size())).copy());
        else rewards.add(new ItemStack(Supplies.IRP.get()));
        var med=pools.get("doc");
        if (!med.isEmpty()) rewards.add(med.get(random.nextInt(med.size())).copy());
        else rewards.add(new ItemStack(Supplies.ENERGY_DRINK.get(),2));
        if (limited) rewards.add(new ItemStack(Supplies.CANNED_SALO.get(),2));
        else rewards.add(new ItemStack(QuestItem.MASTER_KEY.item()));
        if (limited) {
            var food=Supplies.loot(random,SupplyRules.Source.LIMITED);
            if (!food.isEmpty()) rewards.add(food);
            if (random.nextInt(5)==0) rewards.add(new ItemStack(Utopia.TRAINER_TOKEN.get()));
            if (random.nextInt(100)<35) optional(rewards,"flashlightmod:battery");
            if (random.nextInt(100)<10) optional(rewards,"flashieratmosphere:old_flashlight");
        }
        rewards.forEach(Contracts::markFound);
        return rewards;
    }

    private static void optional(List<ItemStack> rewards,String id) {
        var item=ForgeRegistries.ITEMS.getValue(ResourceLocation.tryParse(id));
        if (item!=null && item!=net.minecraft.world.item.Items.AIR) rewards.add(new ItemStack(item));
    }
}
