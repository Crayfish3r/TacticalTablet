package com.makar.utopia.crate;

import com.makar.utopia.Utopia;
import com.makar.utopia.Performance;
import com.makar.utopia.crate.CrateChunkSurvey.Area;
import com.makar.utopia.crate.CrateDropConfig.Zone;
import com.makar.utopia.crate.CrateDropIndex.Flight;
import com.makar.utopia.crate.CrateDropIndex.Closed;
import com.makar.utopia.network.MapNetwork;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Server-thread controller for the configured Lesetsk dimension. */
@Mod.EventBusSubscriber(modid = Utopia.MOD_ID)
public final class CrateDrops {
    static final int DROP_HEIGHT = 120;
    private static final int CANDIDATES_PER_ATTEMPT = 96;
    private static final double LANDING_TOLERANCE = 1.0E-5;
    private static final Map<ServerLevel, Map<Long, LevelChunk>> STARTUP_CHUNKS = new HashMap<>();
    private static CrateDrops active;
    private static boolean startupFinished;

    private final ServerLevel level;
    private final MapNetwork.Geometry geometry;
    private final List<Area> areas = new ArrayList<>();
    private final CrateDropIndex index;
    private final CrateChunkSurvey survey;
    private final Path indexFile;
    private boolean indexWritable;
    private boolean stopping;
    private long nextAttempt;

    private CrateDrops(ServerLevel level, MapNetwork.Geometry geometry) throws IOException {
        this.level = level;
        this.geometry = geometry;
        for (Zone zone : Zone.values()) {
            var polygon = zone.polygon(geometry);
            if (polygon != null) areas.add(new Area(zone, polygon));
        }
        var server = level.getServer();
        indexFile = DimensionType.getStorageFolder(level.dimension(), server.getWorldPath(LevelResource.ROOT))
                .resolve("data").resolve(CrateDropIndex.NAME + ".dat");
        index = CrateDropIndex.read(indexFile);
        level.getDataStorage().set(CrateDropIndex.NAME, index);
        index.begin(geometryKey(), server.overworld().getGameTime());
        indexWritable = index.write(indexFile);
        survey = new CrateChunkSurvey(level, index, areas, this::zoneAt);
        STARTUP_CHUNKS.getOrDefault(level, Map.of()).values().forEach(survey::chunkLoaded);
        for (var entry : List.copyOf(index.flights().entrySet())) {
            Flight flight = entry.getValue();
            if (zoneAt(flight.target()) != flight.zone() || level.isOutsideBuildHeight(flight.target())) {
                index.release(entry.getKey());
            }
        }
    }

    public static void start(ServerLevel level, MapNetwork.Geometry geometry) {
        try {
            active = new CrateDrops(level, geometry);
        } catch (IOException | RuntimeException exception) {
            Utopia.LOGGER.error("Could not initialize the Utopia crate index in {}. Automatic drops are paused",
                    level.dimension().location(), exception);
        } finally {
            STARTUP_CHUNKS.clear();
            startupFinished = true;
        }
    }

    private static CrateDrops forLevel(ServerLevel level) {
        return active != null && active.level == level ? active : null;
    }

    /** Null until the complete port rectangle has been verified, including unloaded chunks. */
    public static Map<Long,PineCrate.Identity> portPines(ServerLevel level) {
        var drops=forLevel(level);
        return drops==null?null:drops.survey.portPines();
    }

    public static long[] pharmacyPines(ServerLevel level) {
        var drops=forLevel(level);
        return drops==null?null:drops.survey.pharmacyPines();
    }

    static void pineChanged(ServerLevel level,BlockPos pos,PineCrate.Identity identity) {
        var drops=forLevel(level);
        if (drops!=null) drops.survey.pineChanged(pos,identity!=null
                && com.makar.utopia.shop.HillContractBlocks.QUEST_PINE_ID.equals(identity.id())?null:identity);
    }

    @SubscribeEvent
    public static void chunkLoaded(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !level.getServer().isSameThread()
                || !(event.getChunk() instanceof LevelChunk chunk)) return;
        if (!startupFinished) {
            STARTUP_CHUNKS.computeIfAbsent(level, unused -> new HashMap<>()).put(chunk.getPos().toLong(), chunk);
        } else {
            CrateDrops drops = forLevel(level);
            if (drops != null) drops.survey.chunkLoaded(chunk);
        }
    }

    @SubscribeEvent
    public static void chunkUnloaded(ChunkEvent.Unload event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !level.getServer().isSameThread()
                || !(event.getChunk() instanceof LevelChunk chunk)) return;
        if (!startupFinished) {
            var chunks = STARTUP_CHUNKS.get(level);
            if (chunks != null) chunks.remove(chunk.getPos().toLong(), chunk);
        } else {
            CrateDrops drops = forLevel(level);
            if (drops != null) drops.survey.chunkUnloaded(chunk);
        }
    }

    @SubscribeEvent
    public static void serverStopping(ServerStoppingEvent event) {
        if (active != null && active.level.getServer() == event.getServer()) active.stopping = true;
    }

    @SubscribeEvent
    public static void serverStopped(ServerStoppedEvent event) {
        if (active != null && active.level.getServer() == event.getServer()) {
            if (active.stopping) {
                active.survey.prepareCheckpoint();
                active.index.checkpoint(event.getServer().overworld().getGameTime());
                active.index.write(active.indexFile);
            }
            active = null;
        }
        STARTUP_CHUNKS.clear();
        startupFinished = false;
    }

    @SubscribeEvent
    public static void tick(TickEvent.LevelTickEvent event) {
        if (event.phase == TickEvent.Phase.END && event.level instanceof ServerLevel level) {
            CrateDrops drops = forLevel(level);
            if (drops != null) drops.tick();
        }
    }

    @SubscribeEvent
    public static void entityLeft(EntityLeaveLevelEvent event) {
        if (!(event.getEntity() instanceof FallingCrateEntity crate) || !crate.isAutomatic()
                || !(event.getLevel() instanceof ServerLevel level) || !level.getServer().isSameThread()) return;
        var reason = crate.getRemovalReason();
        if (reason != null && (reason.shouldDestroy() || reason == Entity.RemovalReason.CHANGED_DIMENSION)) {
            CrateDrops drops = forLevel(level);
            if (drops != null) drops.index.release(crate.getUUID());
        }
    }

    static void blockChanged(ServerLevel level, BlockPos pos, BlockState state) {
        CrateDrops drops = forLevel(level);
        if (drops == null) return;
        Zone zone = IndustrialCrateBlock.isClosed(state) ? drops.zoneAt(pos) : null;
        Closed crate = zone == null ? null : new Closed(zone, state.is(Utopia.LIMITED.get()));
        drops.index.setClosed(pos, crate);
        drops.survey.blockChanged(pos, crate);
    }

    private String geometryKey() {
        var description = new StringBuilder(geometry.dimension().toString())
                .append('/').append(level.getMinBuildHeight()).append('/').append(level.getMaxBuildHeight())
                .append('/').append(geometry.perimeter().vertices());
        for (Area area : areas) description.append('/').append(area.zone().id).append(area.polygon().vertices());
        return description.toString();
    }

    private Zone zoneAt(BlockPos pos) {
        double x = pos.getX() + 0.5;
        double z = pos.getZ() + 0.5;
        for (Area area : areas) {
            if (pos.getX() >= area.minX() && pos.getX() <= area.maxX()
                    && pos.getZ() >= area.minZ() && pos.getZ() <= area.maxZ()
                    && area.polygon().contains(x, z) && geometry.perimeter().contains(x, z)) {
                return area.zone();
            }
        }
        return null;
    }

    private void tick() {
        long started=Performance.Time.CRATE_SURVEY.start();
        try { survey.tick(); }
        finally { Performance.Time.CRATE_SURVEY.end(started); }
        long now = level.getGameTime();
        if (now % 20 == 0) reconcileFlights();
        if (!indexWritable && now % 1200 == 0) indexWritable = index.write(indexFile);
        if (level.players().isEmpty()) {
            nextAttempt = 0;
        } else if (nextAttempt == 0) {
            nextAttempt = now + delay();
        } else if (now >= nextAttempt) {
            nextAttempt = now + delay();
            if (indexWritable) tryDrop();
        }
    }

    private long delay() {
        double u = level.random.nextDouble();
        return Math.round(600 + 1800 * u * u);
    }

    private void reconcileFlights() {
        List<UUID> missing = new ArrayList<>();
        index.flights().forEach((uuid, flight) -> {
            ChunkPos pos = new ChunkPos(flight.target());
            var chunk = level.getChunkSource().getChunkNow(pos.x, pos.z);
            if (chunk == null || !chunk.getFullStatus().isOrAfter(FullChunkStatus.FULL)
                    || !level.areEntitiesLoaded(pos.toLong())) return;
            if (!(level.getEntity(uuid) instanceof FallingCrateEntity crate) || !flight.equals(crate.flight())) {
                missing.add(uuid);
            }
        });
        missing.forEach(index::release);
    }

    private void tryDrop() {
        List<Area> available = new ArrayList<>();
        for (Area area : areas) {
            if (area.hasCells() && hasCapacity(area.zone()) && survey.ready(area)) available.add(area);
        }
        if (available.isEmpty()) return;
        // Draw a uniform first zone, then share the search budget across the remaining zones.
        for (int i = available.size() - 1; i > 0; i--) {
            Collections.swap(available, i, level.random.nextInt(i + 1));
        }
        for (int attempt = 0; attempt < CANDIDATES_PER_ATTEMPT; attempt++) {
            Area area = available.get(attempt % available.size());
            int x = level.random.nextIntBetweenInclusive(area.minX(), area.maxX());
            int z = level.random.nextIntBetweenInclusive(area.minZ(), area.maxZ());
            if (tryColumn(area.zone(), x, z)) return;
        }
    }

    private boolean hasCapacity(Zone zone) {
        return index.closed(zone) + index.inFlight(zone) < zone.limit();
    }

    private boolean tryColumn(Zone zone, int x, int z) {
        var column = new BlockPos.MutableBlockPos(x, 0, z);
        if (zoneAt(column) != zone || !level.isPositionEntityTicking(column)) return false;
        LevelChunk chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
        if (chunk == null || !chunk.getFullStatus().isOrAfter(FullChunkStatus.ENTITY_TICKING)
                || !index.isChecked(chunk.getPos().toLong()) || !level.areEntitiesLoaded(chunk.getPos().toLong())) return false;
        int y = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x & 15, z & 15) + 1;
        var target = new BlockPos(x, y, z);
        if (index.isReserved(target) || y <= level.getMinBuildHeight()) return false;
        var body = Utopia.FALLING_CRATE.get().getDimensions().makeBoundingBox(x + 0.5, y, z + 0.5);
        AABB path = body.expandTowards(0, DROP_HEIGHT, 0);
        if (path.maxY > level.getMaxBuildHeight() || !insideBorder(path)
                || !canPlace(chunk, target, body, null)) return false;
        if (level.getBlockCollisions(null, path).iterator().hasNext()) return false;
        for (int height = y; height < path.maxY; height++) {
            if (!chunk.getFluidState(column.setY(height)).isEmpty()) return false;
        }

        var entity = Utopia.FALLING_CRATE.get().create(level);
        if (entity == null) return false;
        boolean limited = zone.limited.choose(index.limited(zone), () -> level.random.nextInt(100));
        var flight = new Flight(zone, target, limited);
        long generation=limited?0:com.makar.utopia.shop.HillContractBlocks.planFallenGeneration(level,target);
        if (!limited && generation<=0) return false;
        entity.planDrop(flight, chunk.getBlockState(target.below()),generation);
        entity.moveTo(x + 0.5, y + DROP_HEIGHT, z + 0.5,
                Direction.Plane.HORIZONTAL.getRandomDirection(level.random).toYRot(), 0.0f);
        if (!level.addFreshEntity(entity)) return false;
        if (entity.isRemoved() || !hasCapacity(zone) || !index.reserve(entity.getUUID(), flight)) entity.discard();
        return true;
    }

    private boolean insideBorder(AABB box) {
        var border = level.getWorldBorder();
        return box.minX >= border.getMinX() && box.maxX <= border.getMaxX()
                && box.minZ >= border.getMinZ() && box.maxZ <= border.getMaxZ();
    }

    private boolean canPlace(LevelChunk chunk, BlockPos pos, AABB body, FallingCrateEntity entity) {
        if (!chunk.getBlockState(pos).isAir() || !chunk.getFluidState(pos).isEmpty()
                || !Block.canSupportCenter(level, pos.below(), Direction.UP)) return false;
        BlockPos below = pos.below();
        var support = chunk.getBlockState(below).getCollisionShape(level, below,
                entity == null ? CollisionContext.empty() : CollisionContext.of(entity))
                .move(below.getX(), below.getY(), below.getZ());
        return Shapes.collide(Direction.Axis.Y, body, List.of(support), -0.01) >= -LANDING_TOLERANCE
                && !level.getBlockCollisions(entity, body).iterator().hasNext()
                && level.getEntities(entity, body, EntitySelector.NO_SPECTATORS).isEmpty();
    }

    static boolean followsPlan(ServerLevel level, FallingCrateEntity crate) {
        CrateDrops drops = forLevel(level);
        Flight flight = crate.flight();
        if (drops == null || flight == null || !flight.equals(drops.index.flights().get(crate.getUUID()))) return false;
        BlockPos pos = flight.target();
        if (!flight.limited() && !com.makar.utopia.shop.HillContractBlocks.currentFallenGeneration(level,pos,crate.supplyGeneration())) return false;
        return Math.abs(crate.getX() - pos.getX() - 0.5) < LANDING_TOLERANCE
                && Math.abs(crate.getZ() - pos.getZ() - 0.5) < LANDING_TOLERANCE
                && crate.getY() >= pos.getY() - LANDING_TOLERANCE
                && crate.getY() <= pos.getY() + DROP_HEIGHT + LANDING_TOLERANCE;
    }

    /** Returns false while a valid landing is waiting for the zone to be verified. */
    static boolean finishLanding(ServerLevel level, FallingCrateEntity crate) {
        CrateDrops drops = forLevel(level);
        if (drops == null || !followsPlan(level, crate)) return true;
        Flight flight = crate.flight();
        BlockPos pos = flight.target();
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        AABB body = crate.getType().getDimensions().makeBoundingBox(crate.getX(), pos.getY(), crate.getZ());
        Zone zone = flight.zone();
        if (zone.limit() == 0 || chunk == null || Math.abs(crate.getY() - pos.getY()) >= LANDING_TOLERANCE
                || drops.zoneAt(pos) != zone || !drops.insideBorder(body)
                || chunk.getBlockState(pos.below()) != crate.dropSupport()
                || !drops.canPlace(chunk, pos, body, crate)) {
            drops.index.release(crate.getUUID());
            return true;
        }
        if (!drops.indexWritable || drops.areas.stream().noneMatch(area -> area.zone() == zone && drops.survey.ready(area))) {
            return false;
        }
        if (drops.index.closed(zone) + drops.index.inFlight(zone) <= zone.limit()
                && (!flight.limited() || zone.limited.canLand(drops.index.limited(zone)))) {
            BlockState state = (flight.limited() ? Utopia.LIMITED : Utopia.INDUSTRIAL_CRATE).get().defaultBlockState()
                    .setValue(HorizontalDirectionalBlock.FACING, crate.crateDirection());
            if (level.setBlock(pos, state, Block.UPDATE_ALL)) {
                blockChanged(level,pos,level.getBlockState(pos));
                if (!flight.limited() && level.getBlockState(pos)==state)
                    com.makar.utopia.shop.HillContractBlocks.markFallen(level,pos,crate.supplyGeneration());
            }
        }
        drops.index.release(crate.getUUID());
        return true;
    }
}
