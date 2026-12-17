package com.makar.utopia.crate;

import com.makar.utopia.Utopia;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.network.NetworkHooks;

import java.util.ArrayDeque;
import java.util.List;

public final class DeathCrateEntity extends Entity {
    private static final int EMPTY_LIFETIME = 3 * 60 * 20;
    private final ArrayDeque<ItemStack> reserve = new ArrayDeque<>();
    private final SimpleContainer storage = new SimpleContainer(54) {
        @Override public boolean stillValid(Player player) { return canOpen(player); }
        @Override public void setChanged() {
            super.setChanged();
            if (!level().isClientSide) updateDeadline();
        }
    };
    private String ownerName = "";
    private long emptyDeadline = -1;
    private long createdAt = -1;
    private boolean closing;
    private boolean interacting;

    public DeathCrateEntity(EntityType<? extends DeathCrateEntity> type, Level level) {
        super(type, level);
        setNoGravity(true);
        setInvulnerable(true);
    }

    void fill(String name, List<ItemStack> contents) {
        ownerName = name;
        createdAt = level().getGameTime();
        reserve.addAll(contents);
        refill();
    }

    private void refill() {
        for (int slot = 0; !reserve.isEmpty() && slot < storage.getContainerSize(); slot++) {
            if (storage.getItem(slot).isEmpty()) storage.setItem(slot, reserve.removeFirst());
        }
    }

    @Override public void tick() {
        super.tick();
        if (com.makar.utopia.shop.RefugeeWreck.questCoffin(this)) return;
        if (!(level() instanceof ServerLevel server) || interacting) return;
        if (createdAt < 0) createdAt = server.getGameTime();
        if (closing) {
            if (!closeMenus(server)) discard();
            return;
        }
        refill();
        updateDeadline();
        if (expired()) {
            // End all container transactions first. No new interaction can extend the deadline.
            closing=true;
            if (!closeMenus(server)) discard();
        }
    }

    private boolean expired() {
        long now=level().getGameTime();
        if (emptyDeadline>=0) return now>=emptyDeadline;
        int minutes=CrateDropConfig.DEATH_LIFETIME_MINUTES.get();
        return minutes>0 && createdAt>=0 && now-createdAt>=minutes*1200L;
    }

    private boolean closeMenus(ServerLevel server) {
        boolean found=false;
        for (var player:List.copyOf(server.getServer().getPlayerList().getPlayers())) {
            if (player.containerMenu instanceof ChestMenu menu && menu.getContainer()==storage) {
                found=true;
                player.closeContainer();
            }
        }
        return found;
    }

    private void updateDeadline() {
        if (!storage.isEmpty() || !reserve.isEmpty()) {
            emptyDeadline = -1;
        } else if (emptyDeadline < 0) {
            emptyDeadline = level().getGameTime() + EMPTY_LIFETIME;
        }
    }

    private boolean canOpen(Player player) {
        return !closing && (level().isClientSide || !expired())
                && isAlive() && player.isAlive() && !player.isSpectator() && player.level() == level()
                && distanceToSqr(player) <= 36;
    }

    @Override
    public InteractionResult interact(Player player, InteractionHand hand) {
        if (player instanceof ServerPlayer sp && com.makar.utopia.shop.RefugeeWreck.questCoffin(this))
            return com.makar.utopia.shop.RefugeeWreck.interactCoffin(this,sp,hand);
        if (interacting || !canOpen(player)) return InteractionResult.PASS;
        if (level().isClientSide) return InteractionResult.SUCCESS;
        if (!(player instanceof ServerPlayer serverPlayer)) return InteractionResult.PASS;
        interacting=true;
        try {
            return interactServer(serverPlayer,hand);
        } finally {
            interacting=false;
        }
    }

    private InteractionResult interactServer(ServerPlayer player,InteractionHand hand) {
        InteractionHand toolHand = hand == InteractionHand.MAIN_HAND && player.getMainHandItem().isEmpty()
                && player.getOffhandItem().is(Utopia.CROWBAR.get()) ? InteractionHand.OFF_HAND : hand;
        ItemStack held = player.getItemInHand(toolHand);
        if (held.is(Utopia.CROWBAR.get())) {
            closeMenus(player.serverLevel());
            if (spill()) {
                playSound(SoundEvents.ZOMBIE_BREAK_WOODEN_DOOR, 1, 1);
                ((CrowbarItem) held.getItem()).wearFromOpening(held, player, toolHand);
                discard();
            }
        } else {
            refill();
            player.openMenu(new SimpleMenuProvider(
                    (id, inventory, ignored) -> ChestMenu.sixRows(id, inventory, storage),
                    Component.translatable("container.utopia.death_crate", ownerName)));
        }
        return InteractionResult.CONSUME;
    }

    private boolean spill() {
        for (int slot = 0; slot < storage.getContainerSize(); slot++) {
            ItemStack stack = storage.getItem(slot);
            if (stack.isEmpty()) continue;
            if (!release(stack)) return false;
            storage.setItem(slot, ItemStack.EMPTY);
        }
        while (!reserve.isEmpty()) {
            if (!release(reserve.getFirst())) return false;
            reserve.removeFirst();
        }
        return true;
    }

    private boolean release(ItemStack stack) {
        var drop = new ItemEntity(level(), getX(), getY() + 0.75, getZ(), stack.copy());
        drop.setDefaultPickUpDelay();
        if (level().addFreshEntity(drop)) return true;
        Utopia.LOGGER.warn("Could not spill loot from death crate {}; remaining items were retained", getUUID());
        return false;
    }

    @Override public boolean isPickable() { return isAlive(); }
    @Override public boolean canChangeDimensions() { return false; }

    @Override protected AABB makeBoundingBox() {
        return new AABB(getX() - 0.4375, getY(), getZ() - 1, getX() + 0.4375, getY() + 0.6875, getZ() + 1);
    }

    @Override protected void defineSynchedData() { }

    @Override protected void addAdditionalSaveData(CompoundTag tag) {
        tag.putString("OwnerName", ownerName);
        tag.putLong("CreatedAt",createdAt<0?level().getGameTime():createdAt);
        tag.putLong("EmptyDeadline", emptyDeadline);
        var slots = new ListTag();
        for (int slot = 0; slot < storage.getContainerSize(); slot++) {
            slots.add(storage.getItem(slot).save(new CompoundTag()));
        }
        tag.put("Slots", slots);
        var overflow = new ListTag();
        for (var stack : reserve) overflow.add(stack.save(new CompoundTag()));
        tag.put("Reserve", overflow);
    }

    @Override protected void readAdditionalSaveData(CompoundTag tag) {
        ownerName = tag.getString("OwnerName");
        // A pre-upgrade crate receives one full lifetime from its first load.
        createdAt = tag.contains("CreatedAt", Tag.TAG_LONG) ? tag.getLong("CreatedAt") : level().getGameTime();
        var slots = tag.getList("Slots", Tag.TAG_COMPOUND);
        storage.clearContent();
        for (int slot = 0; slot < Math.min(slots.size(), storage.getContainerSize()); slot++) {
            storage.setItem(slot, ItemStack.of(slots.getCompound(slot)));
        }
        reserve.clear();
        var overflow = tag.getList("Reserve", Tag.TAG_COMPOUND);
        for (int i = 0; i < overflow.size(); i++) {
            var stack = ItemStack.of(overflow.getCompound(i));
            if (!stack.isEmpty()) reserve.add(stack);
        }
        emptyDeadline = tag.contains("EmptyDeadline", Tag.TAG_LONG) ? tag.getLong("EmptyDeadline") : -1;
    }

    @Override public Packet<ClientGamePacketListener> getAddEntityPacket() {
        return NetworkHooks.getEntitySpawningPacket(this);
    }
}
