package com.makar.utopia.crate;

import net.minecraft.advancements.CriteriaTriggers;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.Tiers;
import net.minecraftforge.event.ForgeEventFactory;

public final class CrowbarItem extends SwordItem {
    private static final int OPENING_WEAR = Math.round(Tiers.STONE.getUses() / 15.0f);

    /** Transactional wear for the private tutorial model; regular crates keep their original code path. */
    public static ItemStack plannedOpening(ItemStack source) {
        var copy=source.copy();
        if (!copy.isDamageableItem()) return copy;
        int damage=Math.min(copy.getMaxDamage(),copy.getDamageValue()+OPENING_WEAR);
        if (damage>=copy.getMaxDamage()) return ItemStack.EMPTY;
        copy.setDamageValue(damage);
        return copy;
    }

    public CrowbarItem() {
        // Stone contributes one attack point to the modifier. Players contribute another.
        super(Tiers.STONE, 5, -3.2f, new Properties());
    }

    void wearFromOpening(ItemStack stack, ServerPlayer player, InteractionHand hand) {
        if (player.getAbilities().instabuild || !stack.isDamageableItem()) return;

        // Prying uses a fixed cost, independent of the Unbreaking roll for melee hits.
        int damage = Math.min(stack.getMaxDamage(), stack.getDamageValue() + OPENING_WEAR);
        CriteriaTriggers.ITEM_DURABILITY_CHANGED.trigger(player, stack, damage);
        if (damage < stack.getMaxDamage()) {
            stack.setDamageValue(damage);
            return;
        }

        ItemStack broken = stack.copy();
        player.broadcastBreakEvent(hand);
        stack.shrink(1);
        player.awardStat(Stats.ITEM_BROKEN.get(this));
        ForgeEventFactory.onPlayerDestroyItem(player, broken, hand);
    }
}
