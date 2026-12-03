package com.makar.utopia.compat;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;

public final class FracturePointKevlar {
    public static final ResourceLocation ITEM = ResourceLocation.fromNamespaceAndPath(
            "packengine", "fracturepoint_kevlar_plate_level_iiia");
    private static final String DURABILITY_TAG = "PlateDurability";
    // Fracture Point 4.0.0 defines 51 durability for the soft_kevlar material.
    private static final float FULL_DURABILITY = 51;

    private FracturePointKevlar() { }

    public static void addWear(ItemStack plate, RandomSource random) {
        plate.getOrCreateTag().putFloat(DURABILITY_TAG, random.nextIntBetweenInclusive(5, 20));
    }

    public static long sellPrice(ItemStack plate, long fullPrice) {
        CompoundTag tag = plate.getTag();
        if (tag == null || !tag.contains(DURABILITY_TAG)) return fullPrice;
        float durability = tag.getFloat(DURABILITY_TAG);
        if (!Float.isFinite(durability)) return 0;
        double remaining = Mth.clamp(durability, 0, FULL_DURABILITY) / (double) FULL_DURABILITY;
        return Math.max(fullPrice / 10, (long) (fullPrice * remaining));
    }

    public static void copyWear(ItemStack source, ItemStack icon) {
        CompoundTag tag = source.getTag();
        if (tag != null && tag.contains(DURABILITY_TAG)) {
            float durability = tag.getFloat(DURABILITY_TAG);
            icon.getOrCreateTag().putFloat(DURABILITY_TAG, Float.isFinite(durability)
                    ? Mth.clamp(durability, 0, FULL_DURABILITY) : 0);
        }
    }
}
