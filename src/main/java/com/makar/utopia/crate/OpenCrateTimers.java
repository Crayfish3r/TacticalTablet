package com.makar.utopia.crate;

import com.makar.utopia.Utopia;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraftforge.common.capabilities.AutoRegisterCapability;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.CapabilityManager;
import net.minecraftforge.common.capabilities.CapabilityToken;
import net.minecraftforge.common.capabilities.ICapabilitySerializable;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.event.AttachCapabilitiesEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.HashMap;
import java.util.Comparator;
import java.util.TreeSet;
import java.util.Map;

/** The deadline is serialized in the same chunk record as its block. */
@Mod.EventBusSubscriber(modid = Utopia.MOD_ID)
@AutoRegisterCapability
public final class OpenCrateTimers implements ICapabilitySerializable<ListTag> {
    private static final int OPEN_TICKS = 1200;
    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(Utopia.MOD_ID, "open_crate_timers");
    private static final Capability<OpenCrateTimers> CAPABILITY = CapabilityManager.get(new CapabilityToken<>() { });
    private static final int CLEANUP_BUDGET=64;
    private static final Map<ServerLevel,Schedule> ACTIVE = new HashMap<>();

    private record Deadline(long tick,long check) {
        Deadline(long tick) { this(tick,tick); }
    }
    private record Alarm(LevelChunk chunk,OpenCrateTimers timers,BlockPos pos,Deadline deadline) { }
    private static final class Schedule {
        final Map<LevelChunk,OpenCrateTimers> chunks=new HashMap<>();
        final TreeSet<Alarm> queue=new TreeSet<>(Comparator.comparingLong((Alarm a)->a.deadline.check)
                .thenComparingLong(a->a.pos.asLong()));
    }

    private final LazyOptional<OpenCrateTimers> capability = LazyOptional.of(() -> this);
    private final Map<BlockPos, Deadline> deadlines = new HashMap<>();

    @SubscribeEvent
    public static void attach(AttachCapabilitiesEvent<LevelChunk> event) {
        event.addCapability(ID, new OpenCrateTimers());
    }

    @Override
    public <T> LazyOptional<T> getCapability(Capability<T> requested, Direction side) {
        return CAPABILITY.orEmpty(requested, capability);
    }

    @Override
    public ListTag serializeNBT() {
        var list = new ListTag();
        deadlines.forEach((pos, deadline) -> {
            var entry = new CompoundTag();
            entry.putLong("Pos", pos.asLong());
            entry.putLong("Expires", deadline.tick);
            list.add(entry);
        });
        return list;
    }

    @Override
    public void deserializeNBT(ListTag list) {
        deadlines.clear();
        for (Tag tag : list) {
            if (tag instanceof CompoundTag entry && entry.contains("Pos", Tag.TAG_LONG)
                    && entry.contains("Expires", Tag.TAG_LONG)) {
                deadlines.put(BlockPos.of(entry.getLong("Pos")), new Deadline(entry.getLong("Expires")));
            }
        }
    }

    static void changed(ServerLevel level, BlockPos pos, boolean opened) {
        // Temporary evidence crates must not enter the ordinary 60 s cleanup queue.
        if (opened && com.makar.utopia.shop.HillContractBlocks.marked(level,pos)) return;
        // Block callbacks run with the affected full chunk already available.
        LevelChunk chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null) return;
        chunk.getCapability(CAPABILITY).ifPresent(timers -> {
            Deadline old=timers.deadlines.remove(pos);
            if (old!=null) untrack(level,new Alarm(chunk,timers,pos,old));
            if (opened) {
                var deadline=new Deadline(level.getGameTime()+OPEN_TICKS);
                timers.deadlines.put(pos.immutable(),deadline);
                track(level,new Alarm(chunk,timers,pos.immutable(),deadline));
            }
            if (opened || old!=null) chunk.setUnsaved(true);
        });
    }

    @SubscribeEvent
    public static void loaded(ChunkEvent.Load event) {
        if (event.getLevel() instanceof ServerLevel level && level.getServer().isSameThread()
                && event.getChunk() instanceof LevelChunk chunk) {
            chunk.getCapability(CAPABILITY).ifPresent(timers -> {
                timers.deadlines.forEach((pos,deadline)->track(level,new Alarm(chunk,timers,pos,deadline)));
            });
        }
    }

    @SubscribeEvent
    public static void unloaded(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level && level.getServer().isSameThread()) {
            var schedule=ACTIVE.get(level);
            if (schedule==null || !(event.getChunk() instanceof LevelChunk chunk)) return;
            var timers=schedule.chunks.remove(chunk);
            if (timers!=null) timers.deadlines.forEach(
                    (pos,deadline)->untrack(level,new Alarm(chunk,timers,pos,deadline)));
        }
    }

    @SubscribeEvent
    public static void levelUnloaded(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) ACTIVE.remove(level);
    }

    @SubscribeEvent
    public static void tick(TickEvent.LevelTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.level instanceof ServerLevel level)) return;
        var schedule=ACTIVE.get(level);
        if (schedule==null || schedule.queue.isEmpty()) return;
        var active=schedule.queue;
        long now=level.getGameTime();
        for (int i=0;i<CLEANUP_BUDGET && !active.isEmpty() && active.first().deadline.check<=now;i++) {
            var alarm=active.pollFirst();
            var chunk=alarm.chunk;
            var pos=alarm.pos;
            var deadlines=alarm.timers.deadlines;
            if (deadlines.get(pos)!=alarm.deadline) continue;
            var live=level.getChunkSource().getChunkNow(chunk.getPos().x,chunk.getPos().z);
            if (live!=null && live!=chunk) {
                schedule.chunks.remove(chunk);
                continue;
            }
            if (live==chunk) {
                if (chunk.getPos().toLong()!=ChunkPos.asLong(pos) || !IndustrialCrateBlock.isOpen(chunk.getBlockState(pos))
                        || com.makar.utopia.shop.HillContractBlocks.marked(level,pos)) {
                    deadlines.remove(pos);
                    if (deadlines.isEmpty()) schedule.chunks.remove(chunk);
                    chunk.setUnsaved(true);
                    continue;
                }
                if (level.removeBlock(pos,false)) continue;
            }
            // A temporarily inaccessible chunk must not starve other deadlines.
            if (deadlines.get(pos)==alarm.deadline && schedule.chunks.get(chunk)==alarm.timers) {
                var retry=new Deadline(alarm.deadline.tick,now+1);
                deadlines.put(pos,retry);
                active.add(new Alarm(chunk,alarm.timers,pos,retry));
            }
        }
    }

    private static void track(ServerLevel level,Alarm alarm) {
        var schedule=ACTIVE.computeIfAbsent(level,unused->new Schedule());
        schedule.chunks.put(alarm.chunk,alarm.timers);
        schedule.queue.remove(alarm);
        schedule.queue.add(alarm);
    }

    private static void untrack(ServerLevel level,Alarm alarm) {
        var schedule=ACTIVE.get(level);
        if (schedule==null) return;
        if (alarm.timers.deadlines.isEmpty()) schedule.chunks.remove(alarm.chunk);
        var active=schedule.queue;
        var previous=active.ceiling(alarm);
        if (previous!=null && previous.chunk==alarm.chunk && previous.deadline==alarm.deadline
                && previous.pos.equals(alarm.pos)) active.remove(previous);
    }
}
