package com.makar.utopia.crate;

import com.makar.utopia.Performance;

import com.makar.utopia.Utopia;
import com.makar.utopia.boundary.Polygon;
import com.makar.utopia.crate.CrateDropConfig.Zone;
import com.makar.utopia.crate.CrateDropIndex.Closed;
import com.makar.utopia.shop.BodyanRules;
import com.makar.utopia.shop.DocRules;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.util.SimpleBitStorage;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.storage.ChunkStorage;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.IntPredicate;

/** Reads the city's block index a few sections at a time, without requesting chunk tickets. */
final class CrateChunkSurvey {
    private static final int SECTIONS_PER_TICK = 3;
    private static final int CHUNK_COORDINATES_PER_TICK = 48;
    private static final int RETRY_TICKS = 1200;
    private static final String CRATE_ID = "utopia:industrial_crate";
    private static final String LIMITED_ID = "utopia:limited_crate";
    private static final String PINE_ID = "utopia:pine_supply_crate";

    record Area(Zone zone, Polygon polygon, int minX, int minZ, int maxX, int maxZ) {
        Area(Zone zone, Polygon polygon) {
            this(zone, polygon,
                    Mth.ceil(polygon.vertices().stream().mapToDouble(Polygon.Point::x).min().orElseThrow() - 0.5),
                    Mth.ceil(polygon.vertices().stream().mapToDouble(Polygon.Point::z).min().orElseThrow() - 0.5),
                    Mth.floor(polygon.vertices().stream().mapToDouble(Polygon.Point::x).max().orElseThrow() - 0.5),
                    Mth.floor(polygon.vertices().stream().mapToDouble(Polygon.Point::z).max().orElseThrow() - 0.5));
        }

        boolean hasCells() {
            return minX <= maxX && minZ <= maxZ;
        }

        boolean intersects(ChunkPos chunk) {
            if (!hasCells() || chunk.getMaxBlockX() < minX || chunk.getMinBlockX() > maxX
                    || chunk.getMaxBlockZ() < minZ || chunk.getMinBlockZ() > maxZ) return false;
            return polygon.intersectsRectangle(Math.max(minX, chunk.getMinBlockX()) + 0.5,
                    Math.max(minZ, chunk.getMinBlockZ()) + 0.5, Math.min(maxX, chunk.getMaxBlockX()) + 0.5,
                    Math.min(maxZ, chunk.getMaxBlockZ()) + 0.5);
        }
    }

    private static final class Cursor {
        final Area area;
        int x;
        int z;

        Cursor(Area area) {
            this.area = area;
            x = area.minX >> 4;
            z = area.minZ >> 4;
        }

        ChunkPos next() {
            if (!area.hasCells() || z > (area.maxZ >> 4)) return null;
            var chunk = new ChunkPos(x, z);
            if (++x > (area.maxX >> 4)) {
                x = area.minX >> 4;
                z++;
            }
            return chunk;
        }
    }

    private static class Scan {
        final ChunkPos pos;
        final Map<Long, Closed> closed = new HashMap<>();
        LevelChunk live;
        CompletableFuture<Optional<CompoundTag>> read;
        ListTag sections;
        int nextSection;
        boolean restart;

        Scan(ChunkPos pos) {
            this.pos = pos;
        }
    }

    private static final class PineScan extends Scan {
        final Map<Long,PineCrate.Identity> labels=new HashMap<>();
        final Map<Long,PineCrate.Identity> found=new HashMap<>();
        PineScan(ChunkPos pos) { super(pos); }
    }

    private final ServerLevel level;
    private final CrateDropIndex index;
    private final List<Area> areas;
    private final Function<BlockPos, Zone> zoneAt;
    private final List<Cursor> cursors = new ArrayList<>();
    private final Map<Long, LevelChunk> residents = new HashMap<>();
    private final LinkedHashSet<Long> loadedChecks = new LinkedHashSet<>();
    private final LinkedHashMap<Long, Long> retries = new LinkedHashMap<>();
    private final Map<Long,PineCrate.Identity> pines = new HashMap<>();
    private final Map<Long,Long> portChecks = new LinkedHashMap<>();
    private final Map<Long,PineCrate.Identity> view = java.util.Collections.unmodifiableMap(pines);
    private final Map<Long,Long> pharmacyChecks=new LinkedHashMap<>();
    private final Set<Long> pharmacy=new HashSet<>();
    private long[] pharmacyBatch;
    private final Map<Zone,Set<Long>> pending=new java.util.EnumMap<>(Zone.class);
    private PineScan pineScan;
    private Scan scan;
    private int nextCursor;
    private boolean preferInitial;

    CrateChunkSurvey(ServerLevel level, CrateDropIndex index, List<Area> areas, Function<BlockPos, Zone> zoneAt) {
        this.level = level;
        this.index = index;
        this.areas = areas;
        this.zoneAt = zoneAt;
        // The stocktaking rectangle is independent of the industrial drop polygon and quotas.
        for (int x=BodyanRules.MIN_X>>4;x<=BodyanRules.MAX_X>>4;x++)
            for (int z=BodyanRules.MIN_Z>>4;z<=BodyanRules.MAX_Z>>4;z++)
                portChecks.put(ChunkPos.asLong(x,z),0L);
        var vertices=DocRules.AREA.vertices();
        int left=(int)vertices.stream().mapToDouble(Polygon.Point::x).min().orElseThrow()>>4;
        int right=(int)vertices.stream().mapToDouble(Polygon.Point::x).max().orElseThrow()>>4;
        int top=(int)vertices.stream().mapToDouble(Polygon.Point::z).min().orElseThrow()>>4;
        int bottom=(int)vertices.stream().mapToDouble(Polygon.Point::z).max().orElseThrow()>>4;
        for (int x=left;x<=right;x++) for (int z=top;z<=bottom;z++)
            pharmacyChecks.put(ChunkPos.asLong(x,z),0L);
        for (Area area : areas) {
            pending.put(area.zone,new HashSet<>());
            if (!index.isComplete(area.zone)) cursors.add(new Cursor(area));
        }
    }

    void chunkLoaded(LevelChunk chunk) {
        if (pineScan!=null && pineScan.pos.equals(chunk.getPos())) pineScan.restart=true;
        if (!markPending(chunk.getPos())) return;
        long key = chunk.getPos().toLong();
        residents.put(key, chunk);
        loadedChecks.add(key);
        retries.remove(key);
        if (scan != null && scan.pos.equals(chunk.getPos())) scan.restart = true;
    }

    void chunkUnloaded(LevelChunk chunk) {
        residents.remove(chunk.getPos().toLong(), chunk);
    }

    void blockChanged(BlockPos pos, Closed crate) {
        if (scan == null || ChunkPos.asLong(pos) != scan.pos.toLong()) return;
        if (scan.live == null) {
            scan.restart = true;
        } else if (crate == null) {
            scan.closed.remove(pos.asLong());
        } else {
            scan.closed.put(pos.asLong(), crate);
        }
    }

    private boolean markPending(ChunkPos pos) {
        boolean found=false;
        for (Area area:areas) if (area.intersects(pos)) {
            pending.get(area.zone).add(pos.toLong());
            found=true;
        }
        return found;
    }

    boolean ready(Area area) {
        return index.isComplete(area.zone) && pending.get(area.zone).isEmpty()
                && (scan==null || !area.intersects(scan.pos));
    }

    void prepareCheckpoint() {
        var unfinished = new HashSet<>(loadedChecks);
        unfinished.addAll(retries.keySet());
        if (scan != null) unfinished.add(scan.pos.toLong());
        for (long key : unfinished) {
            index.forgetCheck(key);
            var pos = new ChunkPos(key);
            for (Area area : areas) {
                if (area.intersects(pos)) index.markIncomplete(area.zone);
            }
        }
    }

    Map<Long,PineCrate.Identity> portPines() { return portChecks.isEmpty()?view:null; }

    long[] pharmacyPines() {
        if (!pharmacyChecks.isEmpty()) return null;
        if (pharmacyBatch==null) pharmacyBatch=pharmacy.stream().mapToLong(Long::longValue).sorted().toArray();
        // LongArrayTag retains the supplied array. Never share it between player saves.
        return pharmacyBatch.clone();
    }

    void pineChanged(BlockPos pos,PineCrate.Identity identity) {
        if (pineScan!=null && pineScan.pos.toLong()==ChunkPos.asLong(pos)) pineScan.restart=true;
        long key=pos.asLong();
        if (BodyanRules.port(pos.getX(),pos.getZ())) {
            if (portChecks.containsKey(ChunkPos.asLong(pos))) return;
            if (identity==null) pines.remove(key);
            else pines.put(key,identity);
        } else if (DocRules.AREA.contains(pos.getX(),pos.getZ()) && !pharmacyChecks.containsKey(ChunkPos.asLong(pos))) {
            if (identity==null?pharmacy.remove(key):pharmacy.add(key)) pharmacyBatch=null;
        }
    }

    private static PineScan nextPines(Map<Long,Long> queue,long now) {
        for (var entry:queue.entrySet()) if (entry.getValue()<=now) return new PineScan(new ChunkPos(entry.getKey()));
        return null;
    }

    // One shared pine scan budget, independent of automatic industrial crate quotas.
    private void tickPines(long now) {
        if (pineScan==null) pineScan=nextPines(portChecks,now);
        if (pineScan==null) pineScan=nextPines(pharmacyChecks,now);
        if (pineScan==null) return;
        var pos=pineScan.pos;
        boolean port=portChecks.containsKey(pos.toLong());
        var queue=port?portChecks:pharmacyChecks;
        try {
            var live=level.getChunkSource().getChunkNow(pos.x,pos.z);
            if (pineScan.restart || pineScan.live!=live) pineScan=new PineScan(pos);
            if (live!=null) {
                pineScan.live=live;
                if (!scanLoaded(pineScan)) return;
            } else {
                if (pineScan.read==null) { pineScan.read=level.getChunkSource().chunkMap.read(pos); Performance.Counter.CRATE_READ_STARTED.inc(); }
                if (!pineScan.read.isDone() || !scanStored(pineScan)) return;
            }
            if (port) pines.putAll(pineScan.found);
            else pharmacy.addAll(pineScan.found.keySet());
            queue.remove(pos.toLong());
            Performance.Counter.PINE_CHUNKS_CONFIRMED.inc();
        } catch (RuntimeException ex) {
            Utopia.LOGGER.error("Cannot verify pine crates in {}, retrying",pos,ex);
            queue.put(pos.toLong(),now+RETRY_TICKS);
            Performance.Counter.CRATE_RETRIES.inc();
        }
        pineScan=null;
    }

    void tick() {
        if (Performance.enabled()) {
            Performance.Gauge.CRATE_LOADED_CHECKS.set(loadedChecks.size());
            Performance.Gauge.CRATE_RETRY_QUEUE.set(retries.size());
            Performance.Gauge.CRATE_INITIAL_CURSORS.set(cursors.size());
            Performance.Gauge.CRATE_SCAN_ACTIVE.set(scan==null?0:1);
            Performance.Gauge.PINE_PORT_QUEUE.set(portChecks.size());
            Performance.Gauge.PINE_PHARMACY_QUEUE.set(pharmacyChecks.size());
            Performance.Gauge.PINE_SCAN_ACTIVE.set(pineScan==null?0:1);
        }
        long now = level.getGameTime();
        if (!portChecks.isEmpty() || !pharmacyChecks.isEmpty()) tickPines(now);
        if (scan == null) {
            ChunkPos pos = nextChunk(now);
            if (pos == null) return;
            scan = new Scan(pos);
        }
        long key = scan.pos.toLong();
        try {
            LevelChunk live = residents.get(key);
            if (scan.restart || (scan.live != null && scan.live != live) || (scan.read != null && live != null)) {
                scan = new Scan(scan.pos);
            }
            if (live != null) {
                scan.live = live;
                if (!scanLoaded(scan)) return;
            } else {
                if (scan.read == null) {
                    scan.read = level.getChunkSource().chunkMap.read(scan.pos);
                    Performance.Counter.CRATE_READ_STARTED.inc();
                    return;
                }
                if (!scan.read.isDone() || !scanStored(scan)) return;
            }
            index.confirm(key, scan.closed);
            Performance.Counter.CRATE_CHUNKS_CONFIRMED.inc();
            for (var blocked:pending.values()) blocked.remove(key);
            loadedChecks.remove(key);
            retries.remove(key);
            scan = null;
        } catch (RuntimeException exception) {
            Utopia.LOGGER.error("Could not verify Utopia crate counts in {} chunk {}. Drops in affected zones are paused",
                    level.dimension().location(), scan.pos, exception);
            loadedChecks.remove(key);
            markPending(scan.pos);
            retries.put(key, now + RETRY_TICKS);
            Performance.Counter.CRATE_RETRIES.inc();
            scan = null;
        }
    }

    private ChunkPos nextChunk(long now) {
        if (!retries.isEmpty()) {
            var retry = retries.entrySet().iterator().next();
            if (retry.getValue() <= now) {
                long key = retry.getKey();
                retries.remove(key);
                return new ChunkPos(key);
            }
        }
        preferInitial = !preferInitial;
        if (preferInitial || loadedChecks.isEmpty()) {
            ChunkPos initial = nextInitialChunk();
            if (initial != null) return initial;
        }
        return loadedChecks.isEmpty() ? null : new ChunkPos(loadedChecks.iterator().next());
    }

    private ChunkPos nextInitialChunk() {
        for (int examined = 0; examined < CHUNK_COORDINATES_PER_TICK && !cursors.isEmpty(); examined++) {
            Cursor cursor = cursors.get(nextCursor);
            ChunkPos chunk = cursor.next();
            if (chunk == null) {
                index.markComplete(cursor.area.zone);
                cursors.remove(nextCursor);
                if (nextCursor == cursors.size()) nextCursor = 0;
                continue;
            }
            nextCursor = (nextCursor + 1) % cursors.size();
            if (!index.isChecked(chunk.toLong()) && !retries.containsKey(chunk.toLong())
                    && cursor.area.intersects(chunk)) {
                return chunk;
            }
        }
        return null;
    }

    private boolean scanLoaded(Scan job) {
        var sections = job.live.getSections();
        int end = Math.min(job.nextSection + SECTIONS_PER_TICK, sections.length);
        while (job.nextSection < end) {
            int index = job.nextSection++;
            Performance.Counter.CRATE_SECTIONS.inc();
            var section = sections[index];
            if (job instanceof PineScan) {
                if (section.maybeHas(state->state.is(Utopia.PINE.get())))
                    scanSection(job,job.live.getSectionYFromSectionIndex(index),
                            cell->section.getBlockState(cell&15,cell>>8,(cell>>4)&15).is(Utopia.PINE.get()),cell->false);
                else Performance.Counter.CRATE_PALETTE_SKIPPED.inc();
            } else if (section.maybeHas(IndustrialCrateBlock::isClosed)) {
                int sectionY = job.live.getSectionYFromSectionIndex(index);
                scanSection(job, sectionY, cell -> IndustrialCrateBlock.isClosed(
                        section.getBlockState(cell & 15, cell >> 8, (cell >> 4) & 15)),
                        cell -> section.getBlockState(cell & 15, cell >> 8, (cell >> 4) & 15).is(Utopia.LIMITED.get()));
            } else Performance.Counter.CRATE_PALETTE_SKIPPED.inc();
        }
        return job.nextSection == sections.length;
    }

    private boolean scanStored(Scan job) {
        if (job.sections == null) {
            Optional<CompoundTag> stored = job.read.join();
            Performance.Counter.CRATE_READ_JOINED.inc();
            if (stored.isEmpty()) return true; // The region storage confirmed this chunk does not exist.
            CompoundTag chunk = stored.get();
            int version = chunk.contains("DataVersion", Tag.TAG_INT) ? chunk.getInt("DataVersion") : -1;
            if (version > SharedConstants.getCurrentVersion().getDataVersion().getVersion()) {
                throw new IllegalArgumentException("Chunk data comes from a newer Minecraft version");
            }
            if (version < SharedConstants.getCurrentVersion().getDataVersion().getVersion()) {
                chunk = chunk.copy();
                ChunkStorage.injectDatafixingContext(chunk, level.dimension(),
                        level.getChunkSource().getGenerator().getTypeNameForDataFixer());
                chunk = DataFixTypes.CHUNK.updateToCurrentVersion(level.getServer().getFixerUpper(), chunk, version);
            }
            if (!(chunk.get("sections") instanceof ListTag sections)
                    || (!sections.isEmpty() && sections.getElementType() != Tag.TAG_COMPOUND)
                    || !chunk.contains("xPos", Tag.TAG_INT)
                    || !chunk.contains("zPos", Tag.TAG_INT) || chunk.getInt("xPos") != job.pos.x
                    || chunk.getInt("zPos") != job.pos.z) {
                throw new IllegalArgumentException("Missing or misplaced chunk sections");
            }
            job.sections = sections;
            if (job instanceof PineScan port) for (Tag tag:chunk.getList("block_entities",Tag.TAG_COMPOUND)) {
                var entity=(CompoundTag)tag;
                if (!"utopia:pine_label".equals(entity.getString("id"))) continue;
                var pos=new BlockPos(entity.getInt("x"),entity.getInt("y"),entity.getInt("z"));
                port.labels.put(pos.asLong(),PineCrate.Label.read(entity));
            }
        }
        int end = Math.min(job.nextSection + SECTIONS_PER_TICK, job.sections.size());
        while (job.nextSection < end) {
            Performance.Counter.CRATE_SECTIONS.inc();
            readSection(job, job.sections.getCompound(job.nextSection++));
        }
        return job.nextSection == job.sections.size();
    }

    private void readSection(Scan job, CompoundTag section) {
        if (!section.contains("Y", Tag.TAG_BYTE)) throw new IllegalArgumentException("Missing chunk section Y");
        int sectionY = section.getByte("Y");
        int y = sectionY << 4;
        if (y < level.getMinBuildHeight() || y >= level.getMaxBuildHeight() || !section.contains("block_states")) {
            return; // Light-only sections carry no block states.
        }
        decodeStored(section.getCompound("block_states"),job instanceof PineScan,
                (closed, limited) -> scanSection(job, sectionY, closed, limited));
    }

    static void decodeStored(CompoundTag states, BiConsumer<IntPredicate, IntPredicate> scan) {
        decodeStored(states,false,scan);
    }

    private static void decodeStored(CompoundTag states,boolean pine,BiConsumer<IntPredicate, IntPredicate> scan) {
        ListTag palette = states.getList("palette", Tag.TAG_COMPOUND);
        if (palette.isEmpty() || palette.size() > 4096) throw new IllegalArgumentException("Invalid block palette");
        boolean[] closed = new boolean[palette.size()];
        boolean[] limited = new boolean[palette.size()];
        boolean hasClosed = false;
        for (int i = 0; i < palette.size(); i++) {
            CompoundTag state = palette.getCompound(i);
            if (!state.contains("Name", Tag.TAG_STRING)) throw new IllegalArgumentException("Missing block palette name");
            if (pine) {
                closed[i]=PINE_ID.equals(state.getString("Name"));
                hasClosed|=closed[i];
                continue;
            }
            limited[i] = LIMITED_ID.equals(state.getString("Name"));
            if (!limited[i] && !CRATE_ID.equals(state.getString("Name"))) continue;
            String lid = state.getCompound("Properties").getString("lid");
            closed[i] = !lid.equals("open") && !lid.equals("opening");
            hasClosed |= closed[i];
        }
        if (!hasClosed) { Performance.Counter.CRATE_PALETTE_SKIPPED.inc(); return; }
        if (palette.size() == 1) {
            scan.accept(cell -> true, cell -> limited[0]);
        } else {
            long[] packed = states.getLongArray("data");
            var storage = new SimpleBitStorage(Math.max(4, Mth.ceillog2(palette.size())), 4096, packed);
            scan.accept(cell -> closed[storage.get(cell)], cell -> limited[storage.get(cell)]);
        }
    }

    private void scanSection(Scan job, int sectionY, IntPredicate closed, IntPredicate limited) {
        int x = job.pos.getMinBlockX();
        int z = job.pos.getMinBlockZ();
        int y = sectionY << 4;
        int cell = 0;
        try {
        for (; cell < 4096; cell++) {
            if (!closed.test(cell)) continue;
            var pos = new BlockPos(x + (cell & 15), y + (cell >> 8), z + ((cell >> 4) & 15));
            if (job instanceof PineScan port) {
                var identity=job.live==null ? port.labels.getOrDefault(pos.asLong(),PineCrate.MAP)
                        : job.live.getBlockEntity(pos,LevelChunk.EntityCreationType.CHECK) instanceof PineCrate.Label label
                        ? label.identity() : PineCrate.MAP;
                if (com.makar.utopia.shop.HillContractBlocks.QUEST_PINE_ID.equals(identity.id())) continue;
                if (DocRules.AREA.contains(pos.getX(),pos.getZ())) {
                    port.found.put(pos.asLong(),PineCrate.MAP);
                } else if (BodyanRules.port(pos.getX(),pos.getZ())) {
                    port.found.put(pos.asLong(),identity);
                }
                continue;
            }
            Zone zone = zoneAt.apply(pos);
            if (zone != null) job.closed.put(pos.asLong(), new Closed(zone, limited.test(cell)));
        }
        } finally { Performance.Counter.CRATE_CELLS.add(cell); }
    }
}
