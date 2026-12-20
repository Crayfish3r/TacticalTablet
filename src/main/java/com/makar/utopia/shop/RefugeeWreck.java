package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.boundary.CityBoundaries;
import com.makar.utopia.boundary.RefugeeEncounter;
import com.makar.utopia.crate.DeathCrateEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.level.ExplosionEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.Arrays;
import java.util.UUID;

/** One world lease for the fixed wreck site. The lease is persisted for cleanup;
 * unfinished quests are intentionally interrupted on server restart. No chunk forcing.
 * Loot lives in owner-only, take-only menus, not in vanilla barrel inventories. */
@Mod.EventBusSubscriber(modid=Utopia.MOD_ID)
public final class RefugeeWreck extends SavedData {
    private static final String STORE="utopia_refugee054";
    private static final String MARK="UtopiaRefugeeWreck";
    private static final int ALL_WRECK=31;
    UUID owner,attempt;
    long until;
    int killed,placed;
    private boolean cleaning;
    private final UUID[] npcs=new UUID[3], coffins=new UUID[2];
    // 0 = not placed, 1 = air, 2 = source water, 3 = existing empty barrel, 4 = existing coffin model.
    private final int[] original=new int[5];
    // Unloaded old barrels are cleaned independently of the next lease.
    private final UUID[] pending=new UUID[5];
    private final int[] pendingOriginal=new int[5];
    private final SimpleContainer[] loot=new SimpleContainer[5];
    private final long[] glowEnd=new long[3];
    private int seen,failures;
    private long nextSpawn;

    public RefugeeWreck() {}
    static RefugeeWreck get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(RefugeeWreck::load,RefugeeWreck::new,STORE);
    }
    private static RefugeeWreck load(CompoundTag tag) {
        var w=new RefugeeWreck();
        for (int i=2;i<5;i++) if (tag.hasUUID("pending"+i)) {
            w.pending[i]=tag.getUUID("pending"+i); w.pendingOriginal[i]=tag.getInt("pendingOriginal"+i);
        }
        if (!tag.hasUUID("attempt") || !PlayerWallet.jsonActive()&&!tag.hasUUID("owner")) return w;
        try{w.owner=PlayerOwners.locator(tag,"owner");}catch(java.io.IOException ex){throw new IllegalStateException("Cannot resolve refugee wreck owner",ex);}
        w.attempt=tag.getUUID("attempt"); w.until=tag.getLong("until");
        w.placed=tag.getInt("placed")&ALL_WRECK; w.killed=tag.getInt("killed")&7;
        for (int i=0;i<3;i++) if (tag.hasUUID("npc"+i)) w.npcs[i]=tag.getUUID("npc"+i);
        for (int i=0;i<2;i++) if (tag.hasUUID("coffin"+i)) w.coffins[i]=tag.getUUID("coffin"+i);
        for (int i=0;i<5;i++) w.original[i]=tag.getInt("original"+i);
        w.cleaning=true;
        return w;
    }
    @Override public CompoundTag save(CompoundTag tag) {
        for (int i=2;i<5;i++) if (pending[i]!=null) {
            tag.putUUID("pending"+i,pending[i]); tag.putInt("pendingOriginal"+i,pendingOriginal[i]);
        }
        if (free()) return tag;
        tag.putUUID("attempt",attempt); PlayerOwners.put(tag,"owner",owner); tag.putLong("until",until);
        tag.putInt("placed",placed); tag.putInt("killed",killed);
        for (int i=0;i<3;i++) if (npcs[i]!=null) tag.putUUID("npc"+i,npcs[i]);
        for (int i=0;i<2;i++) if (coffins[i]!=null) tag.putUUID("coffin"+i,coffins[i]);
        for (int i=0;i<5;i++) tag.putInt("original"+i,original[i]);
        return tag;
    }
    boolean free() { return attempt==null; }
    boolean operational() { return !free() && !cleaning && System.currentTimeMillis()<until; }
    boolean wreckReady() { return operational() && placed==ALL_WRECK; }
    boolean owns(ServerPlayer p,CompoundTag run) {
        return !free() && PlayerOwners.matches(owner,p) && ContractAttempt.matches(run,attempt);
    }
    void reserve(UUID player,UUID id,long deadline) {
        if (!free()) throw new IllegalStateException("Refugee site already reserved");
        owner=player; attempt=id; until=deadline; setDirty();
    }
    void beginCleanup() { if (!free()) { cleaning=true; setDirty(); } }
    private boolean loaded(ServerLevel level,BlockPos pos) { return level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4)!=null; }
    private void reset() {
        owner=attempt=null; until=0; killed=placed=seen=failures=0; nextSpawn=0; cleaning=false;
        Arrays.fill(npcs,null); Arrays.fill(coffins,null); Arrays.fill(original,0); Arrays.fill(loot,null); Arrays.fill(glowEnd,0);
        setDirty();
    }

    void spawn(ServerPlayer p) {
        var level=p.serverLevel();
        if (!operational() || level.getGameTime()<nextSpawn) return;
        nextSpawn=level.getGameTime()+20;
        for (int i=0;i<3;i++) {
            if ((killed & (1<<i))!=0 || npcs[i]!=null) continue;
            var pos=RefugeeEncounter.POSITIONS.get(i);
            if (!level.isPositionEntityTicking(pos) || !level.hasChunksAt(pos.offset(-2,-4,-2),pos.offset(2,4,2))) continue;
            UUID id=attempt;
            RefugeeEncounter.Spawn result;
            try { result=RefugeeEncounter.spawn(level,owner,id,i,player->RefugeeQuest.combatOwner(player,id)); }
            catch (RuntimeException ex) { Utopia.LOGGER.error("Refugee NPC spawn failed",ex); beginCleanup(); return; }
            if (!result.success()) {
                if (++failures>=15) { Utopia.LOGGER.warn("Refugee quest {}: NPC spawn failed: {}",attempt,result.diagnostic()); beginCleanup(); return; }
                continue;
            }
            npcs[i]=result.npc(); failures=0; setDirty();
        }
    }
    boolean highlight(ServerPlayer p) {
        if (!operational()) return false;
        boolean near=false; var level=p.serverLevel();
        for (int i=0;i<3;i++) {
            if (npcs[i]==null || (killed&(1<<i))!=0 || (seen&(1<<i))!=0) continue;
            if (!(level.getEntity(npcs[i]) instanceof LivingEntity npc) || !npc.isAlive() || p.distanceToSqr(npc)>35*35) continue;
            near=true;
            if (RefugeeEncounter.highlight(level,npcs[i],owner,attempt)) {
                seen|=1<<i;
                glowEnd[i]=level.getGameTime()+60;
            }
        }
        return near || seen!=0;
    }
    boolean isNpc(LivingEntity npc) {
        if (free()) return false;
        int slot=RefugeeEncounter.slot(npc,owner,attempt);
        return slot>=0 && npc.getUUID().equals(npcs[slot]);
    }
    void recordDeath(LivingEntity npc) {
        if (!isNpc(npc)) return;
        int slot=RefugeeEncounter.slot(npc,owner,attempt);
        killed|=1<<slot; setDirty();
    }

    /** true means placed or waiting for chunks; false means a conflict, abort without replacing foreign blocks. */
    boolean place(ServerLevel level) {
        if (!operational()) return false;
        if (placed==ALL_WRECK) return true;
        if (placed!=0) return false; // partial placement is not regenerated
        for (var site:RefugeeLoot.SITES) if (!loaded(level,site.pos())) return true;
        cleanupPending(level);
        for (int i=2;i<5;i++) if (pending[i]!=null) return false;
        for (int i=0;i<2;i++) {
            var pos=RefugeeLoot.SITES.get(i).pos(); var state=level.getBlockState(pos);
            if (!level.getEntitiesOfClass(DeathCrateEntity.class,new net.minecraft.world.phys.AABB(pos).inflate(0.75)).isEmpty()) return false;
            if (state.is(Utopia.DEATH_CRATE_MODEL.get())) original[i]=4;
            else if (!state.isAir() && !state.is(Blocks.WATER)) return false;
        }
        for (int i=2;i<5;i++) {
            var pos=RefugeeLoot.SITES.get(i).pos(); var state=level.getBlockState(pos);
            if (state.isAir()) original[i]=1;
            else if (state.is(Blocks.WATER) && state.getFluidState().isSource()) original[i]=2;
            else if (state.is(Blocks.BARREL) && level.getBlockEntity(pos) instanceof BarrelBlockEntity b
                    && !b.saveWithoutMetadata().contains("LootTable") && b.isEmpty() && !b.getPersistentData().contains(MARK)) original[i]=3;
            else return false;
        }
        try {
            for (int i=0;i<5;i++) {
                var items=RefugeeLoot.contents(i,owner,attempt);
                var inventory=new SimpleContainer(i<2?54:27);
                for (int slot=0;slot<items.size();slot++) inventory.setItem(slot,items.get(slot));
                loot[i]=inventory;
            }
            for (int i=0;i<5;i++) {
                var site=RefugeeLoot.SITES.get(i); var pos=site.pos();
                if (i<2 && original[i]!=4) {
                    var crate=Utopia.DEATH_CRATE.get().create(level);
                    if (crate==null) return false;
                    crate.setPos(pos.getX()+0.5,pos.getY(),pos.getZ()+0.5);
                    crate.getPersistentData().putUUID(MARK,attempt);
                    coffins[i]=crate.getUUID();
                    if (!level.addFreshEntity(crate)) { coffins[i]=null; return false; }
                } else if (i>=2) {
                    if (original[i]!=3 && !level.setBlock(pos,Blocks.BARREL.defaultBlockState(),Block.UPDATE_ALL)) return false;
                    if (!(level.getBlockEntity(pos) instanceof BarrelBlockEntity barrel)) {
                        if (original[i]!=3 && level.getBlockState(pos).is(Blocks.BARREL)) restore(level,pos,original[i]);
                        return false;
                    }
                    barrel.getPersistentData().putUUID(MARK,attempt); barrel.setChanged();
                }
                placed|=1<<i; setDirty();
            }
            return true;
        } catch (RuntimeException ex) { Utopia.LOGGER.error("Refugee wreck placement failed",ex); return false; }
    }
    private static void restore(ServerLevel level,BlockPos pos,int type) {
        if (type==1) level.setBlock(pos,Blocks.AIR.defaultBlockState(),Block.UPDATE_ALL);
        else if (type==2) level.setBlock(pos,Blocks.WATER.defaultBlockState(),Block.UPDATE_ALL);
    }
    private boolean marked(CompoundTag tag) { return !free() && tag.hasUUID(MARK) && attempt.equals(tag.getUUID(MARK)); }
    private static int wreckSlot(BlockPos pos) {
        for (int i=0;i<5;i++) if (RefugeeLoot.SITES.get(i).pos().equals(pos)) return i;
        return -1;
    }
    private boolean validObject(ServerLevel level,int i) {
        if (i<0 || i>=5 || (placed&(1<<i))==0) return false;
        if (i<2 && original[i]==4) return loaded(level,RefugeeLoot.SITES.get(i).pos()) && level.getBlockState(RefugeeLoot.SITES.get(i).pos()).is(Utopia.DEATH_CRATE_MODEL.get());
        if (i<2) return coffins[i]!=null && level.getEntity(coffins[i]) instanceof DeathCrateEntity e && e.isAlive() && marked(e.getPersistentData());
        var pos=RefugeeLoot.SITES.get(i).pos();
        return loaded(level,pos) && level.getBlockEntity(pos) instanceof BarrelBlockEntity b && marked(b.getPersistentData());
    }
    private boolean canLoot(ServerPlayer p,int slot) {
        var r=RefugeeQuest.run(PlayerWallet.journal(p));
        return slot>=0 && slot<loot.length && loot[slot]!=null && wreckReady() && owns(p,r) && "WRECK".equals(r.getString("phase")) && p.isAlive()
                && !p.isCreative() && !p.isSpectator() && System.currentTimeMillis()<r.getLong("until")
                && CityBoundaries.isLesetsk(p.serverLevel()) && validObject(p.serverLevel(),slot)
                && RefugeeLoot.SITES.get(slot).pos().closerToCenterThan(p.position(),6);
    }
    private void open(ServerPlayer p,int slot) {
        if (!canLoot(p,slot) || p.containerMenu!=p.inventoryMenu || !p.inventoryMenu.getCarried().isEmpty()) {
            ContractMechanics.hint(p,"Эта находка сейчас недоступна"); return;
        }
        var site=RefugeeLoot.SITES.get(slot);
        p.openMenu(new SimpleMenuProvider((id,inv,ignored)->new LootMenu(id,inv,this,slot),
                Component.literal(site.coffin()?"Погибший: "+site.refugee():"Бочка с плота")));
    }
    /** Uses vanilla chest protocol but rejects deposits, hotbar swaps and shift-click from player slots. */
    private static final class LootMenu extends ChestMenu {
        private final RefugeeWreck world; private final int slot,size;
        LootMenu(int id,Inventory inv,RefugeeWreck world,int slot) {
            super(slot<2?MenuType.GENERIC_9x6:MenuType.GENERIC_9x3,id,inv,world.loot[slot],slot<2?6:3);
            this.world=world; this.slot=slot; this.size=world.loot[slot].getContainerSize();
        }
        @Override public boolean stillValid(Player p) { return p instanceof ServerPlayer sp && world.canLoot(sp,slot); }
        @Override public ItemStack quickMoveStack(Player p,int index) {
            return index>=0 && index<size && stillValid(p)?super.quickMoveStack(p,index):ItemStack.EMPTY;
        }
        @Override public void clicked(int index,int button,ClickType type,Player p) {
            if (!stillValid(p)) return;
            if (index>=0 && index<size && type!=ClickType.QUICK_MOVE && type!=ClickType.THROW
                    && !(type==ClickType.PICKUP && getCarried().isEmpty())) return;
            super.clicked(index,button,type,p);
        }
    }

    public static boolean questCoffin(Entity e) { return e.getPersistentData().hasUUID(MARK); }
    public static InteractionResult interactCoffin(DeathCrateEntity e,ServerPlayer p,InteractionHand hand) {
        if (hand!=InteractionHand.MAIN_HAND) return InteractionResult.CONSUME;
        var w=get(p.serverLevel());
        for (int i=0;i<2;i++) if (e.getUUID().equals(w.coffins[i]) && w.marked(e.getPersistentData())) { w.open(p,i); return InteractionResult.CONSUME; }
        return InteractionResult.CONSUME;
    }
    private static boolean protectedObject(ServerLevel level,BlockPos pos,int slot) {
        if (slot<0 || !CityBoundaries.isLesetsk(level)) return false;
        if (slot>=2) return level.getBlockEntity(pos) instanceof BarrelBlockEntity b && b.getPersistentData().hasUUID(MARK);
        var w=get(level);
        return !w.free() && (w.placed&(1<<slot))!=0 && w.original[slot]==4 && level.getBlockState(pos).is(Utopia.DEATH_CRATE_MODEL.get());
    }
    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void use(PlayerInteractEvent.RightClickBlock e) {
        if (!(e.getEntity() instanceof ServerPlayer p)) return;
        int slot=wreckSlot(e.getPos());
        if (!protectedObject(p.serverLevel(),e.getPos(),slot)) return;
        e.setCancellationResult(InteractionResult.SUCCESS); e.setCanceled(true);
        if (e.getHand()==InteractionHand.MAIN_HAND) get(p.serverLevel()).open(p,slot);
    }
    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void breakWreck(BlockEvent.BreakEvent e) {
        if (e.getLevel() instanceof ServerLevel level && protectedObject(level,e.getPos(),wreckSlot(e.getPos()))) e.setCanceled(true);
    }
    @SubscribeEvent
    public static void explosion(ExplosionEvent.Detonate e) {
        if (!(e.getLevel() instanceof ServerLevel level)) return;
        e.getAffectedBlocks().removeIf(pos->protectedObject(level,pos,wreckSlot(pos)));
    }
    @SubscribeEvent
    public static void join(EntityJoinLevelEvent e) {
        if (!(e.getLevel() instanceof ServerLevel level) || !CityBoundaries.isLesetsk(level)) return;
        var tag=e.getEntity().getPersistentData();
        if (!tag.hasUUID(MARK) && !tag.hasUUID(RefugeeLoot.ATTEMPT_KEY)) return;
        var w=get(level); UUID id=e.getEntity().getUUID();
        boolean current=w.operational() && (tag.hasUUID(MARK)?w.marked(tag) && Arrays.asList(w.coffins).contains(id)
                :w.attempt.equals(tag.getUUID(RefugeeLoot.ATTEMPT_KEY)) && Arrays.asList(w.npcs).contains(id));
        if (!current) e.setCanceled(true);
    }

    private void cleanupPending(ServerLevel level) {
        for (int i=2;i<5;i++) {
            UUID old=pending[i]; if (old==null) continue;
            var pos=RefugeeLoot.SITES.get(i).pos(); if (!loaded(level,pos)) continue;
            if (level.getBlockEntity(pos) instanceof BarrelBlockEntity b && b.getPersistentData().hasUUID(MARK)
                    && old.equals(b.getPersistentData().getUUID(MARK))) {
                // Keep anything deposited by another mod/hopper; never delete foreign inventory.
                if (pendingOriginal[i]!=3 && b.isEmpty()) {
                    restore(level,pos,pendingOriginal[i]);
                    if (level.getBlockEntity(pos)==b) continue;
                } else { b.getPersistentData().remove(MARK); b.setChanged(); }
            }
            pending[i]=null; pendingOriginal[i]=0; setDirty();
        }
    }
    void maintenance(ServerLevel level) {
        cleanupPending(level);
        for (int i=0;i<3;i++) if (npcs[i]!=null && glowEnd[i]!=0 && (cleaning || level.getGameTime()>=glowEnd[i])) {
            RefugeeEncounter.clearHighlight(level,npcs[i]); glowEnd[i]=0;
        }
        if (!cleaning) return;
        for (var p:level.getServer().getPlayerList().getPlayers()) if (p.containerMenu instanceof LootMenu m && m.world==this) p.closeContainer();
        for (int i=0;i<3;i++) if (npcs[i]!=null) { RefugeeEncounter.remove(level,attempt,npcs[i]); npcs[i]=null; }
        for (int i=0;i<2;i++) {
            if (coffins[i]!=null && level.getEntity(coffins[i]) instanceof DeathCrateEntity e && marked(e.getPersistentData())) e.discard();
            coffins[i]=null; placed&=~(1<<i);
        }
        for (int i=2;i<5;i++) {
            if ((placed&(1<<i))==0) continue;
            if (pending[i]!=null && !pending[i].equals(attempt)) continue;
            pending[i]=attempt; pendingOriginal[i]=original[i]; placed&=~(1<<i);
        }
        if (placed==0) reset(); else setDirty();
        cleanupPending(level);
    }
}
