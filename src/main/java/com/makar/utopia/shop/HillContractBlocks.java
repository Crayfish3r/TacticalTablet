package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.boundary.CityBoundaries;
import com.makar.utopia.crate.IndustrialCrateBlock;
import com.makar.utopia.crate.PineCrate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ObserverBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.common.capabilities.AutoRegisterCapability;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.CapabilityManager;
import net.minecraftforge.common.capabilities.CapabilityToken;
import net.minecraftforge.common.capabilities.ICapabilitySerializable;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.event.AttachCapabilitiesEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingEntityUseItemEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.level.ExplosionEvent;
import net.minecraftforge.event.level.PistonEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.*;

/** A bounded projection into already loaded chunks. The marker is saved with the chunk,
 * not in a separate world ledger. Never claim or overwrite a pre-existing map block. */
@AutoRegisterCapability
@Mod.EventBusSubscriber(modid=Utopia.MOD_ID)
public final class HillContractBlocks implements ICapabilitySerializable<ListTag> {
    // Distinguish temporary pine blocks from regular port stock, including stored-chunk surveys.
    public static final UUID QUEST_PINE_ID=UUID.fromString("a3ba20c0-9348-4e31-bf01-076e5bf48517");
    private static final ResourceLocation ID=ResourceLocation.fromNamespaceAndPath(Utopia.MOD_ID,"hill_contract_blocks");
    private static final Capability<HillContractBlocks> CAP=CapabilityManager.get(new CapabilityToken<>() {});
    private enum Type { EVIDENCE, PINE, OBSERVER, DOOR_LOWER, DOOR_UPPER }
    private static final Map<BlockPos,Type> SITES=sites();
    private static Map<BlockPos,Type> sites() {
        var map=new HashMap<BlockPos,Type>();
        HillRules.FIRST.forEach(s->map.put(HillContracts.pos(s),Type.EVIDENCE));
        HillRules.PATROL.forEach(s->map.put(HillContracts.pos(s),Type.PINE));
        map.put(HillContracts.pos(HillRules.SNACKS),Type.PINE);
        map.put(HillContracts.pos(HillRules.PART),Type.PINE);
        map.put(HillContracts.pos(HillRules.MECHANISM),Type.OBSERVER);
        map.put(SupplyContracts.DOOR,Type.DOOR_LOWER);
        map.put(SupplyContracts.DOOR.above(),Type.DOOR_UPPER);
        map.put(SupplyContracts.MED_BOX,Type.PINE);
        SupplyContracts.PATIENT_BOXES.forEach(pos->map.put(pos,Type.PINE));
        return Map.copyOf(map);
    }
    private final Set<BlockPos> installed=new HashSet<>();
    private final Map<BlockPos,Long> fallingLoot=new HashMap<>();
    private final LazyOptional<HillContractBlocks> capability=LazyOptional.of(()->this);
    @SubscribeEvent public static void attach(AttachCapabilitiesEvent<LevelChunk> event) {
        var provider=new HillContractBlocks();
        event.addCapability(ID,provider);
        event.addListener(provider.capability::invalidate);
    }
    @Override public <T> LazyOptional<T> getCapability(Capability<T> requested,Direction side) {
        return CAP.orEmpty(requested,capability);
    }
    @Override public ListTag serializeNBT() {
        var list=new ListTag();
        for (var pos:installed) { var entry=new CompoundTag(); entry.putLong("Pos",pos.asLong()); list.add(entry); }
        for (var e:fallingLoot.entrySet()) {
            var entry=new CompoundTag(); entry.putLong("Pos",e.getKey().asLong()); entry.putBoolean("Fallen",true);
            entry.putLong("Generation",e.getValue()); list.add(entry);
        }
        return list;
    }
    @Override public void deserializeNBT(ListTag list) {
        installed.clear(); fallingLoot.clear();
        for (Tag tag:list) if (tag instanceof CompoundTag entry && entry.contains("Pos",Tag.TAG_LONG)) {
            var pos=BlockPos.of(entry.getLong("Pos"));
            if (entry.getBoolean("Fallen")) {
                // Old markers have a deterministic first generation across restarts.
                long generation=entry.contains("Generation",Tag.TAG_LONG)?entry.getLong("Generation"):1;
                if (fallingLoot.size()<65536) fallingLoot.put(pos,Math.max(1,generation));
            }
            else if (SITES.containsKey(pos)) installed.add(pos);
        }
    }
    private static LevelChunk loaded(ServerLevel level,BlockPos pos) {
        return level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
    }
    /** Reserve the generation in the flight's own NBT before it can enter the world. */
    public static long planFallenGeneration(ServerLevel level,BlockPos pos) {
        return Market.nextSupplyGeneration(level,pos);
    }
    public static boolean currentFallenGeneration(ServerLevel level,BlockPos pos,long generation) {
        return generation>0 && generation==Market.nextSupplyGeneration(level,pos);
    }
    /** Compatibility entry for a genuinely new direct placement, never a recovered flight. */
    public static void markFallen(ServerLevel level,BlockPos pos) {
        markFallen(level,pos,planFallenGeneration(level,pos));
    }
    public static void markFallen(ServerLevel level,BlockPos pos,long generation) {
        if (!currentFallenGeneration(level,pos,generation)) return;
        var chunk=loaded(level,pos); if(chunk==null)return;
        chunk.getCapability(CAP).ifPresent(marker->{
            Long prior=marker.fallingLoot.put(pos.immutable(),generation);
            if(prior==null || prior.longValue()!=generation)chunk.setUnsaved(true);
        });
    }
    public static void clearFallen(ServerLevel level,BlockPos pos) {
        var chunk=loaded(level,pos); if(chunk==null)return;
        chunk.getCapability(CAP).ifPresent(marker->{ if(marker.fallingLoot.remove(pos)!=null)chunk.setUnsaved(true); });
    }
    public static boolean fallen(ServerLevel level,BlockPos pos) { return generation(level,pos)>0; }
    static long generation(ServerLevel level,BlockPos pos) {
        var chunk=loaded(level,pos);
        return chunk==null?0:chunk.getCapability(CAP).map(c->c.fallingLoot.getOrDefault(pos,0L)).orElse(0L);
    }
    /** Reconcile a stale chunk against the authoritative committed claim. Never generate loot.
     * If projection fails, retain the marker and still consume the interaction. */
    public static boolean reconcileSupplyClaim(ServerLevel level,BlockPos pos) {
        long generation=generation(level,pos);
        if (generation<=0 || !Market.supplyClaimed(level,pos,generation)) return false;
        if (IndustrialCrateBlock.projectSupplyClaim(level,pos)) clearFallen(level,pos);
        return true;
    }
    private static BlockState door(Type type,boolean open) {
        return Utopia.JAIL_DOOR.get().defaultBlockState()
                .setValue(net.minecraft.world.level.block.DoorBlock.FACING,Direction.NORTH)
                .setValue(net.minecraft.world.level.block.DoorBlock.HINGE,net.minecraft.world.level.block.state.properties.DoorHingeSide.LEFT)
                .setValue(net.minecraft.world.level.block.DoorBlock.HALF,type==Type.DOOR_LOWER?net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER:net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER)
                .setValue(net.minecraft.world.level.block.DoorBlock.OPEN,open);
    }
    private static boolean doorType(Type type) {return type==Type.DOOR_LOWER||type==Type.DOOR_UPPER;}
    private static BlockState state(Type type) {
        return switch(type) {
            case EVIDENCE -> IndustrialCrateBlock.storyState(true,true);
            case PINE -> Utopia.PINE.get().defaultBlockState().setValue(PineCrate.OPEN,false);
            case DOOR_LOWER,DOOR_UPPER -> door(type,false);
            case OBSERVER -> Blocks.OBSERVER.defaultBlockState().setValue(ObserverBlock.FACING,Direction.SOUTH)
                    .setValue(ObserverBlock.POWERED,false);
        };
    }
    private static boolean matches(BlockState current,Type type) {
        if (doorType(type)) return current==door(type,false)||current==door(type,true);
        if (type==Type.OBSERVER) return current.is(Blocks.OBSERVER) && current.getValue(ObserverBlock.FACING)==Direction.SOUTH;
        return current==state(type);
    }
    /** Marker only: placement callbacks need this even before the new BlockState is present. */
    public static boolean marked(ServerLevel level,BlockPos pos) {
        if (!SITES.containsKey(pos)) return false;
        var chunk=loaded(level,pos);
        return chunk!=null && chunk.getCapability(CAP).map(c->c.installed.contains(pos)).orElse(false);
    }
    public static boolean owned(ServerLevel level,BlockPos pos) {
        if (!marked(level,pos)) return false;
        return matches(level.getBlockState(pos),SITES.get(pos));
    }
    @SubscribeEvent public static void tick(TickEvent.LevelTickEvent event) {
        if (event.phase==TickEvent.Phase.END && event.level instanceof ServerLevel level
                && CityBoundaries.isLesetsk(level) && level.getGameTime()%20==0) reconcile(level);
    }
    static void reconcile(ServerLevel level) {
        if (Contracts.book==null || !CityBoundaries.isLesetsk(level)) return;
        long now=System.currentTimeMillis();
        Set<BlockPos> desired=new HashSet<>();
        boolean open=false;
        for (var p:level.players()) if (Contracts.eligible(p)) {
            desired.addAll(HillContracts.required(p,now)); desired.addAll(SupplyContracts.required(p,now));
            open|=SupplyContracts.openDoor(p,now);
        }
        reconcileDoor(level,desired.contains(SupplyContracts.DOOR),open);
        for (var entry:SITES.entrySet()) {
            var pos=entry.getKey(); var type=entry.getValue(); if(doorType(type))continue; var chunk=loaded(level,pos);
            if (chunk==null) continue;
            chunk.getCapability(CAP).ifPresent(marker->{
                var current=chunk.getBlockState(pos);
                boolean known=marker.installed.contains(pos);
                if (known && !matches(current,type)) {
                    // Admin edits or another system replaced the block: never delete that replacement.
                    marker.installed.remove(pos); chunk.setUnsaved(true); known=false;
                }
                if (!desired.contains(pos)) {
                    if (known && level.setBlock(pos,Blocks.AIR.defaultBlockState(),Block.UPDATE_CLIENTS)) {
                        marker.installed.remove(pos); chunk.setUnsaved(true);
                    }
                    return;
                }
                if (known || !current.isAir() || !level.getWorldBorder().isWithinBounds(pos)
                        || !level.getEntities((net.minecraft.world.entity.Entity) null,new AABB(pos),EntitySelector.NO_SPECTATORS).isEmpty()) return;
                marker.installed.add(pos); chunk.setUnsaved(true);
                if (!level.setBlock(pos,state(type),Block.UPDATE_CLIENTS) || !matches(chunk.getBlockState(pos),type)) {
                    marker.installed.remove(pos); chunk.setUnsaved(true);
                }
            });
        }
    }
    private static void reconcileDoor(ServerLevel level,boolean desired,boolean open) {
        var bottom=SupplyContracts.DOOR; var top=bottom.above();var chunk=loaded(level,bottom);
        if(chunk==null)return;
        chunk.getCapability(CAP).ifPresent(marker->{
            boolean low=marker.installed.contains(bottom)&&matches(chunk.getBlockState(bottom),Type.DOOR_LOWER);
            boolean high=marker.installed.contains(top)&&matches(chunk.getBlockState(top),Type.DOOR_UPPER);
            if(!low&&marker.installed.remove(bottom))chunk.setUnsaved(true);
            if(!high&&marker.installed.remove(top))chunk.setUnsaved(true);
            if(!desired||low!=high) {
                if(low && level.setBlock(bottom,Blocks.AIR.defaultBlockState(),Block.UPDATE_CLIENTS)) {marker.installed.remove(bottom);chunk.setUnsaved(true);}
                if(high && level.setBlock(top,Blocks.AIR.defaultBlockState(),Block.UPDATE_CLIENTS)) {marker.installed.remove(top);chunk.setUnsaved(true);}
                return;
            }
            if(low) {
                if(chunk.getBlockState(bottom)!=door(Type.DOOR_LOWER,open))level.setBlock(bottom,door(Type.DOOR_LOWER,open),Block.UPDATE_CLIENTS);
                if(chunk.getBlockState(top)!=door(Type.DOOR_UPPER,open))level.setBlock(top,door(Type.DOOR_UPPER,open),Block.UPDATE_CLIENTS);
                return;
            }
            if(!chunk.getBlockState(bottom).isAir()||!chunk.getBlockState(top).isAir()||!level.getWorldBorder().isWithinBounds(bottom)
                    || !level.getEntities((net.minecraft.world.entity.Entity)null,new AABB(bottom).expandTowards(0,1,0),EntitySelector.NO_SPECTATORS).isEmpty())return;
            marker.installed.add(bottom);marker.installed.add(top);chunk.setUnsaved(true);
            if(!level.setBlock(bottom,door(Type.DOOR_LOWER,open),Block.UPDATE_CLIENTS)
                    || !level.setBlock(top,door(Type.DOOR_UPPER,open),Block.UPDATE_CLIENTS)) {
                if(matches(chunk.getBlockState(bottom),Type.DOOR_LOWER))level.setBlock(bottom,Blocks.AIR.defaultBlockState(),Block.UPDATE_CLIENTS);
                if(matches(chunk.getBlockState(top),Type.DOOR_UPPER))level.setBlock(top,Blocks.AIR.defaultBlockState(),Block.UPDATE_CLIENTS);
                marker.installed.remove(bottom);marker.installed.remove(top);chunk.setUnsaved(true);
            }
        });
    }
    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void use(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !owned(level,event.getPos())) return;
        if (event.getHand()==InteractionHand.MAIN_HAND && event.getEntity() instanceof ServerPlayer p
                && !SupplyContracts.use(p,event.getPos()) && !HillContracts.use(p,event.getPos()))
            p.displayClientMessage(Component.literal("Квестовый объект • нет доступной цели"),true);
        event.setCancellationResult(InteractionResult.SUCCESS); event.setCanceled(true);
    }
    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void breakBlock(BlockEvent.BreakEvent event) {
        if (event.getLevel() instanceof ServerLevel level && owned(level,event.getPos())) event.setCanceled(true);
    }
    @SubscribeEvent public static void explosion(ExplosionEvent.Detonate event) {
        if (event.getLevel() instanceof ServerLevel level) event.getAffectedBlocks().removeIf(pos->owned(level,pos));
    }
    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void piston(PistonEvent.Pre event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        var resolver=event.getStructureHelper();
        if (resolver!=null && resolver.resolve() && (resolver.getToPush().stream().anyMatch(pos->owned(level,pos))
                || resolver.getToDestroy().stream().anyMatch(pos->owned(level,pos)))) event.setCanceled(true);
    }
    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void food(LivingEntityUseItemEvent.Start event) {
        if (HillContracts.bound(event.getItem()) || SupplyContracts.bound(event.getItem())) event.setCanceled(true);
    }
}
