package com.makar.utopia.inventory;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.LinkedHashMap;
import java.util.Map;

/** Plans changes against the main inventory without changing the live stacks. */
public final class InventoryPlan {
    private final Inventory inventory;
    private final Map<Integer, ItemStack> changes = new LinkedHashMap<>();

    public InventoryPlan(Inventory inventory) {
        this.inventory = inventory;
    }

    public void set(int slot, ItemStack stack) {
        changes.put(slot, stack);
    }

    public boolean add(ItemStack item) {
        // A caller can keep planning other rewards when this one does not fit.
        Map<Integer, ItemStack> added = new LinkedHashMap<>();
        int remaining = item.getCount();
        int limit = Math.min(item.getMaxStackSize(), inventory.getMaxStackSize());
        for (int slot = 0; slot < Inventory.INVENTORY_SIZE && remaining > 0; slot++) {
            ItemStack current = changes.getOrDefault(slot, inventory.getItem(slot));
            if (current.isEmpty() || !ItemStack.isSameItemSameTags(current, item)) continue;
            int amount = Math.min(remaining, limit - current.getCount());
            if (amount <= 0) continue;
            added.put(slot, current.copyWithCount(current.getCount() + amount));
            remaining -= amount;
        }
        for (int slot = 0; slot < Inventory.INVENTORY_SIZE && remaining > 0; slot++) {
            if (!changes.getOrDefault(slot, inventory.getItem(slot)).isEmpty()) continue;
            int amount = Math.min(remaining, limit);
            added.put(slot, item.copyWithCount(amount));
            remaining -= amount;
        }
        if (remaining != 0) return false;
        changes.putAll(added);
        return true;
    }

    public Map<Integer, ItemStack> changes() {
        return Map.copyOf(changes);
    }

    public void apply() {
        changes.forEach(inventory::setItem);
        inventory.setChanged();
    }
}
