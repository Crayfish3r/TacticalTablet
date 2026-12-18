package com.makar.utopia.shop;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import java.io.IOException;
import java.util.UUID;

/** Run from the existing server-rules probe after registry bootstrap. */
public final class UsedItemsProbe {
    public static void verify() {
        try {
            var stack=new ItemStack(Items.IRON_PICKAXE);
            stack.setDamageValue(37);
            stack.setHoverName(Component.literal("Secondary test"));
            var extra=new CompoundTag(); extra.putString("serial","original"); extra.putIntArray("test",new int[]{1,2,3});
            stack.getOrCreateTag().put("CustomData",extra);
            stack.getOrCreateTag().putBoolean(ContractItems.FOUND,true);
            var before=stack.save(new CompoundTag());
            String payload=UsedItems.capture(stack,1);
            var lot=new UsedStock.Lot("HILL/minecraft:iron_pickaxe/",1,payload,12345,true);
            var restored=UsedItems.forPurchase(UUID.randomUUID().toString(),lot);
            var expected=before.copy(); expected.getCompound("tag").remove(ContractItems.FOUND);
            if(!restored.save(new CompoundTag()).equals(expected) || restored.getDamageValue()!=37 || !stack.save(new CompoundTag()).equals(before))
                throw new AssertionError("Secondary original NBT/condition/source changed");
            stack.getOrCreateTag().putUUID(ContractItems.CARGO,UUID.randomUUID());
            try { UsedItems.capture(stack,1); throw new AssertionError("Bound item accepted"); } catch(IOException expectedFailure) { }
            var apples=new ItemStack(Items.APPLE,8); apples.getOrCreateTag().putString("custom","same stack");
            if(!UsedItems.preservesRemainder(apples,apples.copyWithCount(5),5)) throw new AssertionError("Partial sale remainder");
            com.makar.utopia.Utopia.LOGGER.info("USED_ITEMS_PROBE PASSED");
        } catch(IOException ex) { throw new AssertionError("Secondary NBT roundtrip",ex); }
    }
}
