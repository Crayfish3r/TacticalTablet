package com.makar.utopia.compat;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.nbt.Tag;
import net.minecraftforge.registries.ForgeRegistries;
import java.lang.reflect.Method;
import java.util.Map;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;

public final class FracturePointKevlar {
    public static final ResourceLocation ITEM = ResourceLocation.fromNamespaceAndPath(
            "packengine", "fracturepoint_kevlar_plate_level_iiia");
    private static final String DURABILITY_TAG = "PlateDurability";
    private record Spec(String material,String tier) {}
    private static final Map<ResourceLocation,Spec> PLATES=Map.of(
            ITEM,new Spec("soft_kevlar","level_iiia"),
            ResourceLocation.fromNamespaceAndPath("packengine","fracturepoint_polyethylene_plate_level_iii"),new Spec("polyethylene","level_iii"),
            ResourceLocation.fromNamespaceAndPath("packengine","fracturepoint_ceramic_plate_level_iv"),new Spec("ceramic","level_iv"),
            ResourceLocation.fromNamespaceAndPath("packengine","fracturepoint_steel_plate_level_iii"),new Spec(null,"level_iii"),
            ResourceLocation.fromNamespaceAndPath("packengine","fracturepoint_composite_plate_level_iv"),new Spec(null,"level_iv"));

    public static boolean plate(ResourceLocation id) { return id!=null && PLATES.containsKey(id); }

    // Fracture Point 4.0.0. Resolve the actual pack definition, including overrides.
    private record Api(Method plateOf,Method material,Method tier,Method lookup,Method durability) {
        static Api load() {
            try {
                var actions=Class.forName("com.raiiiden.fracturepoint.plate.PlateActions");
                var plate=actions.getMethod("plateOf",ItemStack.class);
                var content=Class.forName("com.raiiiden.fracturepoint.pack.PackContent");
                var lookup=content.getMethod("material",ResourceLocation.class);
                return new Api(plate,plate.getReturnType().getMethod("material"),plate.getReturnType().getMethod("tier"),
                        lookup,lookup.getReturnType().getMethod("durability"));
            } catch (ReflectiveOperationException | LinkageError | RuntimeException unavailable) { return null; }
        }
    }
    private static final class Holder { static final Api API=Api.load(); }
    public static float maximum(ItemStack stack) {
        var id=ForgeRegistries.ITEMS.getKey(stack.getItem());
        if (!plate(id)) return 0;
        var api=Holder.API;
        if (api==null) return 0;
        try {
            var action=api.plateOf.invoke(null,stack);
            if (action==null) return 0;
            var spec=PLATES.get(id);
            var material=(ResourceLocation)api.material.invoke(action);
            if (material==null || !material.getNamespace().equals("fracturepoint")
                    || spec.material!=null && !("fracturepoint:"+spec.material).equals(material.toString())
                    || !("fracturepoint:"+spec.tier).equals(api.tier.invoke(action).toString())) return 0;
            var definition=api.lookup.invoke(null,material);
            if (definition==null) return 0;
            float max=(float)api.durability.invoke(definition);
            return Float.isFinite(max) && max>0?max:0;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException unavailable) { return 0; }
    }

    private static float durability(ItemStack stack,float max) {
        CompoundTag tag=stack.getTag();
        // PlateActions.stackFor writes a float only for a worn plate.
        if (tag==null || !tag.contains(DURABILITY_TAG)) return max;
        if (!tag.contains(DURABILITY_TAG,Tag.TAG_FLOAT)) return -1;
        float value=tag.getFloat(DURABILITY_TAG);
        return Float.isFinite(value) && value>=0 && value<=max?value:-1;
    }
    public static double remaining(ItemStack stack) {
        float max=maximum(stack);
        float value=durability(stack,max);
        return max>0 && value>=0?value/(double)max:-1;
    }
    public static boolean full(ItemStack stack) {
        return remaining(stack)==1;
    }

    private FracturePointKevlar() { }

    public static void addWear(ItemStack plate, RandomSource random) {
        plate.getOrCreateTag().putFloat(DURABILITY_TAG, random.nextIntBetweenInclusive(5, 20));
    }

    public static long sellPrice(ItemStack plate, long fullPrice) {
        float max=maximum(plate);
        float value=durability(plate,max);
        if (max<=0 || value<max*0.5D) return 0;
        // Only kevlar previously had a condition-adjusted bid.
        return plate.is(ForgeRegistries.ITEMS.getValue(ITEM))?(long)(fullPrice*(value/(double)max)):fullPrice;
    }

    public static void copyWear(ItemStack source, ItemStack icon) {
        float max=maximum(source);
        float value=durability(source,max);
        if (value>=0 && value<max) icon.getOrCreateTag().putFloat(DURABILITY_TAG,value);
    }
}
