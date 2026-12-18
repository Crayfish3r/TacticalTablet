package com.makar.utopia.shop;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;

/** Packed safe: not a BlockItem, cannot bypass server placement via vanilla placement. */
public final class SafeItem extends Item {
    public SafeItem() { super(new Properties().stacksTo(1)); }
    @Override public InteractionResult useOn(UseOnContext ctx) {
        if(ctx.getLevel().isClientSide) return InteractionResult.SUCCESS;
        if(ctx.getPlayer() instanceof ServerPlayer p) Safes.place(p,ctx);
        return InteractionResult.CONSUME;
    }
}
