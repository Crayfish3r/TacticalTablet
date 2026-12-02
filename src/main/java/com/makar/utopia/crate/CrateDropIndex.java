package com.makar.utopia.crate;

import com.makar.utopia.Utopia;
import com.makar.utopia.crate.CrateDropConfig.Zone;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Persistent counts include unloaded chunks. All mutations run on the server thread. */
final class CrateDropIndex extends SavedData {
    static final String NAME = "utopia_crate_drops";
    private static final int VERSION = 1;

    record Flight(Zone zone, BlockPos target) { }

    private final Map<Long, Map<Long, Zone>> blocks = new HashMap<>();
    private final Map<UUID, Flight> flights = new HashMap<>();
    private final Map<BlockPos, UUID> reservedPositions = new HashMap<>();
    private final Set<Long> checkedChunks = new HashSet<>();
    private final Set<Zone> complete = EnumSet.noneOf(Zone.class);
    private final long[] closedCounts = new long[Zone.values().length];
    private final long[] flightCounts = new long[Zone.values().length];
    private String geometry = "";
    private long checkpoint = -1;

    static CrateDropIndex read(Path file) throws IOException {
        CompoundTag root;
        try (var input = Files.newInputStream(file)) {
            root = NbtIo.readCompressed(input);
        } catch (NoSuchFileException exception) {
            return new CrateDropIndex();
        }
        CompoundTag data = root.getCompound("data");
        if (data.getInt("Version") != VERSION) throw new IOException("Unrecognized crate index format");
        var index = new CrateDropIndex();
        index.geometry = data.getString("Geometry");
        if (data.contains("Checkpoint", Tag.TAG_LONG)) index.checkpoint = data.getLong("Checkpoint");
        for (Tag tag : data.getList("Complete", Tag.TAG_STRING)) {
            Zone zone = Zone.byId(tag.getAsString());
            if (zone != null) index.complete.add(zone);
        }
        for (long chunk : data.getLongArray("CheckedChunks")) index.checkedChunks.add(chunk);
        for (Tag tag : data.getList("ClosedBlocks", Tag.TAG_COMPOUND)) {
            var entry = (CompoundTag) tag;
            Zone zone = Zone.byId(entry.getString("Zone"));
            if (zone != null && entry.contains("Pos", Tag.TAG_LONG)) {
                index.setClosed(BlockPos.of(entry.getLong("Pos")), zone);
            }
        }
        for (Tag tag : data.getList("Flights", Tag.TAG_COMPOUND)) {
            var entry = (CompoundTag) tag;
            Zone zone = Zone.byId(entry.getString("Zone"));
            if (zone != null && entry.hasUUID("Entity") && entry.contains("Pos", Tag.TAG_LONG)) {
                index.reserve(entry.getUUID("Entity"), new Flight(zone, BlockPos.of(entry.getLong("Pos"))));
            }
        }
        index.setDirty(false);
        return index;
    }

    void begin(String geometry, long gameTime) {
        if (checkpoint != gameTime || !this.geometry.equals(geometry)) {
            blocks.clear();
            checkedChunks.clear();
            complete.clear();
            Arrays.fill(closedCounts, 0);
        }
        this.geometry = geometry;
        checkpoint = -1;
        setDirty();
    }

    void checkpoint(long gameTime) {
        checkpoint = gameTime;
        setDirty();
    }

    boolean isChecked(long chunk) {
        return checkedChunks.contains(chunk);
    }

    void forgetCheck(long chunk) {
        if (checkedChunks.remove(chunk)) setDirty();
    }

    boolean isComplete(Zone zone) {
        return complete.contains(zone);
    }

    void markComplete(Zone zone) {
        if (complete.add(zone)) setDirty();
    }

    void markIncomplete(Zone zone) {
        if (complete.remove(zone)) setDirty();
    }

    long closed(Zone zone) {
        return closedCounts[zone.ordinal()];
    }

    long inFlight(Zone zone) {
        return flightCounts[zone.ordinal()];
    }

    Map<UUID, Flight> flights() {
        return flights;
    }

    boolean isReserved(BlockPos pos) {
        return reservedPositions.containsKey(pos);
    }

    boolean reserve(UUID uuid, Flight flight) {
        if (flights.containsKey(uuid) || reservedPositions.putIfAbsent(flight.target, uuid) != null) return false;
        flights.put(uuid, flight);
        flightCounts[flight.zone.ordinal()]++;
        setDirty();
        return true;
    }

    void release(UUID uuid) {
        Flight flight = flights.remove(uuid);
        if (flight == null) return;
        reservedPositions.remove(flight.target, uuid);
        flightCounts[flight.zone.ordinal()]--;
        setDirty();
    }

    void confirm(long chunk, Map<Long, Zone> found) {
        var previous = blocks.getOrDefault(chunk, Map.of());
        if (!previous.equals(found)) {
            for (Zone zone : previous.values()) closedCounts[zone.ordinal()]--;
            for (Zone zone : found.values()) closedCounts[zone.ordinal()]++;
            if (found.isEmpty()) blocks.remove(chunk);
            else blocks.put(chunk, new HashMap<>(found));
            setDirty();
        }
        if (checkedChunks.add(chunk)) setDirty();
    }

    void setClosed(BlockPos pos, Zone zone) {
        long chunk = ChunkPos.asLong(pos);
        long cell = pos.asLong();
        Zone previous;
        if (zone == null) {
            var entries = blocks.get(chunk);
            if (entries == null) return;
            previous = entries.remove(cell);
            if (entries.isEmpty()) blocks.remove(chunk);
        } else {
            previous = blocks.computeIfAbsent(chunk, unused -> new HashMap<>()).put(cell, zone);
        }
        if (previous == zone) return;
        if (previous != null) closedCounts[previous.ordinal()]--;
        if (zone != null) closedCounts[zone.ordinal()]++;
        setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag data) {
        data.putInt("Version", VERSION);
        data.putString("Geometry", geometry);
        data.putLong("Checkpoint", checkpoint);
        var completeTags = new ListTag();
        for (Zone zone : complete) completeTags.add(StringTag.valueOf(zone.id));
        data.put("Complete", completeTags);
        data.putLongArray("CheckedChunks", checkedChunks.stream().mapToLong(Long::longValue).toArray());
        var closedTags = new ListTag();
        for (var entries : blocks.values()) {
            entries.forEach((pos, zone) -> closedTags.add(positionTag(pos, zone)));
        }
        data.put("ClosedBlocks", closedTags);
        var flightTags = new ListTag();
        flights.forEach((uuid, flight) -> {
            var entry = positionTag(flight.target.asLong(), flight.zone);
            entry.putUUID("Entity", uuid);
            flightTags.add(entry);
        });
        data.put("Flights", flightTags);
        return data;
    }

    private static CompoundTag positionTag(long pos, Zone zone) {
        var entry = new CompoundTag();
        entry.putLong("Pos", pos);
        entry.putString("Zone", zone.id);
        return entry;
    }

    @Override
    public void save(File file) {
        if (isDirty()) write(file.toPath());
    }

    boolean write(Path file) {
        try {
            Files.createDirectories(file.getParent());
            Path temp = Files.createTempFile(file.getParent(), NAME, ".tmp");
            try {
                var root = new CompoundTag();
                root.put("data", save(new CompoundTag()));
                NbtIo.writeCompressed(NbtUtils.addCurrentDataVersion(root), temp.toFile());
                try {
                    Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException exception) {
                    Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temp);
            }
            setDirty(false);
            return true;
        } catch (IOException exception) {
            Utopia.LOGGER.error("Could not save the Utopia crate index to {}", file, exception);
            return false;
        }
    }
}
