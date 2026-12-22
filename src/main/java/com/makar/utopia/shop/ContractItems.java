package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.inventory.InventoryPlan;
import com.makar.utopia.shop.ContractBook.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Shared by card previews and authoritative hand-in. A null plan only inspects slots. */
final class ContractItems {
    static final String CARGO="UtopiaCargo";
    static final String FOUND="UtopiaFound";

    private ContractItems() {}

    static boolean issue(InventoryPlan plan,CompoundTag run,ItemStack cargo) {
        UUID token=UUID.randomUUID();
        cargo.getOrCreateTag().putUUID(CARGO,token);
        if (!plan.add(cargo)) return false;
        run.putUUID(CARGO,token);
        return true;
    }

    static boolean matches(ItemStack stack,CompoundTag run) {
        var tag=stack.getTag();
        return tag!=null && tag.hasUUID(CARGO) && run.hasUUID(CARGO)
                && tag.getUUID(CARGO).equals(run.getUUID(CARGO));
    }

    static int delivery(ServerPlayer p, Step step, InventoryPlan plan,CompoundTag run) {
        int count = 0;
        Set<UUID> owners = new HashSet<>();
        int slots=run.hasUUID(DocRules.KEY)?p.getInventory().getContainerSize():36;
        for (int i=0; i<slots && count < step.count(); i++) {
            var stack = p.getInventory().getItem(i);
            var tag = stack.getTag();
            if (stack.isEmpty() || tag == null) continue;
            if ((run.hasUUID(DocRules.KEY) || tag.hasUUID(DocRules.KEY)) && !DocJobs.belongs(tag,run)) continue;
            if (run.hasUUID(PortStore.KEY) && (!tag.hasUUID(PortStore.KEY)
                    || !run.getUUID(PortStore.KEY).equals(tag.getUUID(PortStore.KEY)))) continue;
            if (step.kind() == Kind.TAGS) {
                if (!stack.is(Utopia.DOG_TAG.get()) || !tag.hasUUID("Owner") || !tag.hasUUID("Death")
                        || p.getUUID().equals(tag.getUUID("Owner")) || !owners.add(tag.getUUID("Owner"))) continue;
            } else if (!tag.getBoolean(FOUND) ||
                    !step.target().equals(String.valueOf(ForgeRegistries.ITEMS.getKey(stack.getItem())))) continue;
            int take = step.kind() == Kind.TAGS ? 1 : Math.min(step.count()-count,stack.getCount());
            if (plan != null) plan.set(i,take == stack.getCount() ? ItemStack.EMPTY : stack.copyWithCount(stack.getCount()-take));
            count += take;
        }
        return count;
    }

    static boolean consumeCargo(ServerPlayer p, CompoundTag run, InventoryPlan plan) {
        if (HillContracts.reworked(run)) return HillContracts.consumeCargo(p,run,plan);
        if (!run.hasUUID(CARGO)) return true;
        for (int i=0; i<p.getInventory().getContainerSize(); i++) {
            var stack = p.getInventory().getItem(i);
            if (matches(stack,run)) {
                if (plan != null) plan.set(i,ItemStack.EMPTY);
                return true;
            }
        }
        return false;
    }
}
