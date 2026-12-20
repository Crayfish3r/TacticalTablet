package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Exact slot contents of the five doc_last_signal containers.
 * A new list of independent stacks is built per placement, never per opening.
 * No world mutation and no reward transaction occur here. */
final class RefugeeLoot {
    static final String QUEST = "doc_last_signal";
    static final String QUEST_KEY = "UtopiaQuest";
    static final String ATTEMPT_KEY = "UtopiaRefugeeAttempt";
    static final String OWNER_KEY = "UtopiaRefugeeOwner";
    static final String NAME_KEY = "Refugee";

    record Site(BlockPos pos, String refugee) {
        boolean coffin() { return refugee != null; }
    }

    static final List<Site> SITES = List.of(
            new Site(new BlockPos(-118, 53, -466), "Ветер"),
            new Site(new BlockPos(-121, 52, -478), "Весло"),
            new Site(new BlockPos(-122, 53, -469), null),
            new Site(new BlockPos(-116, 52, -476), null),
            new Site(new BlockPos(-115, 52, -471), null));

    private RefugeeLoot() { }

    static List<ItemStack> contents(int slot, UUID owner, UUID attempt) {
        if (owner == null || attempt == null) throw new IllegalArgumentException("Missing quest identity");
        var items = new ArrayList<ItemStack>();
        switch (slot) {
            case 0 -> {
                items.add(tag("Ветер", owner, attempt));
                items.add(item("packengine:fracturepoint_soviet_boots", 1));
                items.add(item("packengine:fracturepoint_fsb_vkpo_cap", 1));
                items.add(item("packengine:fracturepoint_soviet_officer_chestplate", 1));
                items.add(item("utopia:vodka", 1));
                items.add(item("utopia:vodka", 1));
                items.add(found(2));
                items.add(found(2));
                items.add(found(3));
                items.add(item("moderndamage:cat7_tourniquet", 1));
                items.add(item("moderndamage:sterile_gauze", 3));
            }
            case 1 -> {
                items.add(tag("Весло", owner, attempt));
                items.add(found(2));
                items.add(found(2));
                items.add(found(3));
                items.add(found(2));
                var crowbar = item("utopia:crowbar", 1);
                crowbar.setDamageValue(45);
                items.add(crowbar);
                var gun = item("tacz:modern_kinetic_gun", 1);
                var nbt = gun.getOrCreateTag();
                nbt.putString("GunId", "tacz:deagle");
                nbt.putInt("GunCurrentAmmoCount", 4);
                nbt.putString("GunFireMode", "SEMI");
                nbt.putBoolean("HasBulletInBarrel", false);
                items.add(gun);
                items.add(ammo(4));
                items.add(ammo(2));
                items.add(ammo(3));
                items.add(ammo(1));
                items.add(item("packengine:fracturepoint_soviet_boots", 1));
            }
            case 2 -> {
                var sight = item("tacz:attachment", 1);
                sight.getOrCreateTag().putString("AttachmentId", "tacz:sight_deltapoint_pistol");
                items.add(sight);
                items.add(item("utopia:smuggled_cargo", 1));
                items.add(item("moderndamage:cat7_tourniquet", 2));
            }
            case 3 -> {
                for (int count : new int[]{2, 2, 1, 2, 1}) items.add(found(count));
                items.add(item("moderndamage:sterile_gauze", 1));
                items.add(item("moderndamage:sterile_gauze", 2));
            }
            case 4 -> {
                items.add(item("moderndamage:dr_stitch_suture", 1));
                items.add(item("utopia:portable_signal_antenna", 1));
            }
            default -> throw new IllegalArgumentException("Unknown wreck container " + slot);
        }
        return List.copyOf(items);
    }

    /** Check all item registry IDs before offering the quest; do not silently omit loot. */
    static void validateItems() {
        var dummy = new UUID(0, 0);
        for (int slot = 0; slot < SITES.size(); slot++) contents(slot, dummy, dummy);
    }

    private static ItemStack item(String id, int count) {
        var key = ResourceLocation.tryParse(id);
        var item = key == null ? null : ForgeRegistries.ITEMS.getValue(key);
        if (item == null || item == Items.AIR) throw new IllegalStateException("Missing quest item: " + id);
        var stack = new ItemStack(item, count);
        if (count < 1 || count > stack.getMaxStackSize())
            throw new IllegalStateException("Invalid quest stack: " + id + " x" + count);
        return stack;
    }

    private static ItemStack found(int count) {
        var stack = item("utopia:hardtack", count);
        Contracts.markFound(stack);
        return stack;
    }

    private static ItemStack ammo(int count) {
        var stack = item("tacz:ammo", 1);
        stack.getOrCreateTag().putString("AmmoId", "tacz:50ae");
        if (count < 1 || count > stack.getMaxStackSize())
            throw new IllegalStateException("Invalid quest ammo stack: tacz:50ae x" + count
                    + " (max " + stack.getMaxStackSize() + ")");
        stack.setCount(count);
        return stack;
    }

    private static ItemStack tag(String name, UUID owner, UUID attempt) {
        var stack = new ItemStack(Utopia.DOG_TAG.get());
        var nbt = stack.getOrCreateTag();
        nbt.putString(QUEST_KEY, QUEST);
        nbt.putUUID(ATTEMPT_KEY, attempt);
        if(owner.equals(new UUID(0,0))&&attempt.equals(new UUID(0,0)))nbt.putUUID(OWNER_KEY,owner);else PlayerOwners.put(nbt,OWNER_KEY,owner);
        nbt.putString(NAME_KEY, name);
        nbt.putString("OwnerName", name);
        stack.setHoverName(Component.literal(name));
        // No Owner/Death UUIDs: this is not a player kill tag for normal TAGS orders.
        return stack;
    }

    static boolean matches(ItemStack stack, String name, UUID owner, UUID attempt) {
        if (owner == null || attempt == null || !stack.is(Utopia.DOG_TAG.get())) return false;
        if (!"Весло".equals(name) && !"Ветер".equals(name)) return false;
        var nbt = stack.getTag();
        return nbt != null && QUEST.equals(nbt.getString(QUEST_KEY))
                && name.equals(nbt.getString(NAME_KEY)) && PlayerOwners.tagMatches(nbt,OWNER_KEY,owner)
                && nbt.hasUUID(ATTEMPT_KEY)
                && attempt.equals(nbt.getUUID(ATTEMPT_KEY));
    }
}
