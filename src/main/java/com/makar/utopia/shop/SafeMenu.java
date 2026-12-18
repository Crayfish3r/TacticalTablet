package com.makar.utopia.shop;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import java.util.UUID;

/** Vanilla 9x6 screen, deliberately cursor-free: shift-click commits one stack transfer. */
final class SafeMenu extends ChestMenu {
    private final ServerPlayer owner;
    private final SafeStore.Key key;
    private final UUID safeId;
    private final SimpleContainer storage;
    private long revision;
    SafeMenu(int id,Inventory inv,ServerPlayer owner,SafeStore.Safe safe) { this(id,inv,owner,safe,new SimpleContainer(SafeStore.SIZE)); }
    private SafeMenu(int id,Inventory inv,ServerPlayer owner,SafeStore.Safe safe,SimpleContainer storage) {
        super(MenuType.GENERIC_9x6,id,inv,storage,6); this.owner=owner; key=safe.key(); safeId=safe.id(); this.storage=storage; refresh();
    }
    ServerPlayer owner() { return owner; }
    private void refresh() {
        var s=Safes.live(key); if(s==null || !s.id().equals(safeId)) return;
        revision=s.revision(); for(int i=0;i<SafeStore.SIZE;i++) storage.setItem(i,s.items().get(i).copy());
    }
    @Override public boolean stillValid(Player player) { return player==owner && Safes.valid(this,owner,key,safeId); }
    @Override public void clicked(int slot,int button,ClickType type,Player player) {
        if(player==owner && type==ClickType.QUICK_MOVE && (button==0 || button==1) && stillValid(player))
            Safes.transfer(this,owner,key,safeId,revision,slot);
        refresh(); broadcastFullState();
    }
    @Override public ItemStack quickMoveStack(Player player,int slot) { return ItemStack.EMPTY; }
    @Override public boolean canTakeItemForPickAll(ItemStack item,net.minecraft.world.inventory.Slot slot) { return false; }
    void release() { Safes.closed(this,owner,key,safeId); }
    @Override public void removed(Player player) { super.removed(player); release(); }
}
