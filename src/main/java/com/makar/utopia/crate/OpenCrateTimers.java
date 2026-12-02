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
import java.util.List;
import java.util.Map;

/** The deadline is serialized in the same chunk record as its block. */
@Mod.EventBusSubscriber(modid = Utopia.MOD_ID)
@AutoRegisterCapability
public final class OpenCrateTimers implements ICapabilitySerializable<ListTag> {
    private static final int OPEN_TICKS = 1200;
    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(Utopia.MOD_ID, "open_crate_timers");
    private static final Capability<OpenCrateTimers> CAPABILITY = CapabilityManager.get(new CapabilityToken<>() { });
    private static final Map<ServerLevel, Map<LevelChunk, OpenCrateTimers>> ACTIVE = new HashMap<>();

    private record Deadline(long tick) { }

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
        // Block callbacks run with the affected full chunk already available.
        LevelChunk chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null) return;
        chunk.getCapability(CAPABILITY).ifPresent(timers -> {
            if (opened) {
                timers.deadlines.put(pos.immutable(), new Deadline(level.getGameTime() + OPEN_TICKS));
                track(level, chunk, timers);
                chunk.setUnsaved(true);
            } else if (timers.deadlines.remove(pos) != null) {
                chunk.setUnsaved(true);
            }
        });
    }

    @SubscribeEvent
    public static void loaded(ChunkEvent.Load event) {
        if (event.getLevel() instanceof ServerLevel level && level.getServer().isSameThread()
                && event.getChunk() instanceof LevelChunk chunk) {
            chunk.getCapability(CAPABILITY).ifPresent(timers -> {
                if (!timers.deadlines.isEmpty()) track(level, chunk, timers);
            });
        }
    }

    @SubscribeEvent
    public static void unloaded(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level && level.getServer().isSameThread()) {
            var active = ACTIVE.get(level);
            if (active != null) active.remove(event.getChunk());
        }
    }

    @SubscribeEvent
    public static void levelUnloaded(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) ACTIVE.remove(level);
    }

    @SubscribeEvent
    public static void tick(TickEvent.LevelTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.level instanceof ServerLevel level)) return;
        var active = ACTIVE.get(level);
        if (active == null || active.isEmpty()) return;
        for (LevelChunk chunk : List.copyOf(active.keySet())) {
            OpenCrateTimers timers = active.get(chunk);
            if (timers == null || level.getChunkSource().getChunkNow(chunk.getPos().x, chunk.getPos().z) != chunk) continue;
            timers.expire(level, chunk);
            if (timers.deadlines.isEmpty()) active.remove(chunk, timers);
        }
    }

    private static void track(ServerLevel level, LevelChunk chunk, OpenCrateTimers timers) {
        ACTIVE.computeIfAbsent(level, unused -> new HashMap<>()).put(chunk, timers);
    }

    private void expire(ServerLevel level, LevelChunk chunk) {
        long now = level.getGameTime();
        var due = new HashMap<BlockPos, Deadline>();
        deadlines.forEach((pos, deadline) -> {
            if (deadline.tick <= now) due.put(pos, deadline);
        });
        due.forEach((pos, deadline) -> {
            if (deadlines.get(pos) != deadline) return;
            if (chunk.getPos().toLong() != ChunkPos.asLong(pos)
                    || !IndustrialCrateBlock.isOpen(chunk.getBlockState(pos))) {
                deadlines.remove(pos);
                chunk.setUnsaved(true);
            } else {
                level.removeBlock(pos, false);
            }
        });
    }
}
