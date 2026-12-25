package com.makar.utopia.boundary;

import com.makar.utopia.Utopia;
import com.makar.utopia.network.MapNetwork;
import com.tacz.guns.api.item.gun.FireMode;
import dev.zuma.tacticalnpc.api.SpawnMemberSpec;
import dev.zuma.tacticalnpc.api.TacticalNpcWorldApi;
import dev.zuma.tacticalnpc.api.WorldNpcSpawnRequest;
import dev.zuma.tacticalnpc.api.WorldNpcSpawnResult;
import dev.zuma.tacticalnpc.core.NpcDifficulty;
import dev.zuma.tacticalnpc.core.OrderState;
import dev.zuma.tacticalnpc.entity.TacticalNpcEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDropsEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

public final class RedZoneWaves {
    private static final String TEAM = "utopia_red_guard";
    static final ResourceLocation[] SKINS = {
            ResourceLocation.fromNamespaceAndPath(Utopia.MOD_ID, "textures/entity/military_1.png"),
            ResourceLocation.fromNamespaceAndPath(Utopia.MOD_ID, "textures/entity/military_2.png")
    };
    private static final long UPDATE_TICKS = 20;
    private static final long SYNC_TICKS = 100;
    private static final int PLACEMENT_ATTEMPTS = 48;
    private static RedZoneWaves active;

    private enum Arms {
        AK47("ak47", FireMode.AUTO),
        M16("m16a4", FireMode.BURST),
        AWM("ai_awp", FireMode.SEMI);

        final SpawnMemberSpec spec;
        final FireMode mode;

        Arms(String gun, FireMode mode) {
            this.mode = mode;
            spec = new SpawnMemberSpec(ResourceLocation.fromNamespaceAndPath("tacz", gun),
                    TacticalNpcEntity.AmmoPolicy.INFINITE, 0, OrderState.Kind.DEFEND_AREA, 48, NpcDifficulty.HARD);
        }
    }

    private static final class Defence {
        final Polygon polygon;
        final int capacity;
        final WaveSchedule cadence;
        final int minX, maxX, minZ, maxZ;
        final UUID encounter = UUID.randomUUID();
        final Set<UUID> defenders = new HashSet<>();

        Defence(Polygon polygon, int capacity, long gameTime) {
            this.polygon = polygon;
            this.capacity = capacity;
            this.cadence = new WaveSchedule(gameTime);
            minX = (int) Math.floor(polygon.vertices().stream().mapToDouble(Polygon.Point::x).min().orElseThrow());
            maxX = (int) Math.ceil(polygon.vertices().stream().mapToDouble(Polygon.Point::x).max().orElseThrow());
            minZ = (int) Math.floor(polygon.vertices().stream().mapToDouble(Polygon.Point::z).min().orElseThrow());
            maxZ = (int) Math.ceil(polygon.vertices().stream().mapToDouble(Polygon.Point::z).max().orElseThrow());
        }
    }

    private final ServerLevel level;
    private final EnumMap<MapDistrict, Defence> zones = new EnumMap<>(MapDistrict.class);
    private final EnumSet<Arms> reportedWeapons = EnumSet.noneOf(Arms.class);

    private RedZoneWaves(ServerLevel level) {
        this.level = level;
        addZone(MapDistrict.PIER, 4);
        addZone(MapDistrict.FACTORY, 6);
    }

    private void addZone(MapDistrict district, int capacity) {
        Polygon polygon = CityBoundaries.district(district);
        if (polygon != null) zones.put(district, new Defence(polygon, capacity, level.getGameTime()));
    }

    @SubscribeEvent
    public static void tick(TickEvent.LevelTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.level instanceof ServerLevel level)
                || !CityBoundaries.isLesetsk(level)) return;
        long now = level.getGameTime();
        if (active == null) {
            active = new RedZoneWaves(level);
            active.sync();
        }
        if (now % UPDATE_TICKS != 0) return;
        boolean advanced = false;
        for (var zone : active.zones.values()) advanced |= active.update(zone, now);
        if (advanced || now % SYNC_TICKS == 0) active.sync();
    }

    private boolean update(Defence zone, long now) {
        zone.defenders.removeIf(id -> {
            var guard = level.getEntity(id);
            if (guard == null || !guard.isAlive()) return true;
            if (zone.polygon.contains(guard.getX(), guard.getZ())) return false;
            TacticalNpcWorldApi.remove(level, zone.encounter, id);
            return true;
        });
        boolean advanced = zone.cadence.advance(now, zone.defenders.size(), zone.capacity);
        if (!zone.cadence.needsDefender(zone.defenders.size(), zone.capacity)) return advanced;

        var random = level.getRandom();
        for (int attempt = 0; attempt < PLACEMENT_ATTEMPTS
                && zone.cadence.needsDefender(zone.defenders.size(), zone.capacity); attempt++) {
            int x = random.nextIntBetweenInclusive(zone.minX, zone.maxX);
            int z = random.nextIntBetweenInclusive(zone.minZ, zone.maxZ);
            if (!zone.polygon.contains(x + 0.5, z + 0.5)) continue;
            var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
            if (chunk == null) continue;
            int y = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x & 15, z & 15) + 1;
            var origin = new Vec3(x + 0.5, y, z + 0.5);
            if (!allowsSpawn(zone, origin)) continue;
            Arms arms = Arms.values()[random.nextInt(Arms.values().length)];
            var result = TacticalNpcWorldApi.spawn(new WorldNpcSpawnRequest(level, origin, random.nextFloat() * 360, 0,
                    arms.spec, arms.mode, TEAM, SKINS[random.nextInt(SKINS.length)], zone.encounter,
                    feet -> allowsSpawn(zone, feet), player -> canAttack(zone, player), false, true));
            if (result.success()) {
                DeathCause.identify(level.getEntity(result.npcId()),zone==zones.get(MapDistrict.PIER)
                        ?DeathCause.Role.PIER:DeathCause.Role.FACTORY);
                zone.defenders.add(result.npcId());
                zone.cadence.spawned();
            } else if (result.status() == WorldNpcSpawnResult.Status.INVALID_WEAPON && reportedWeapons.add(arms)) {
                Utopia.LOGGER.warn("Could not equip red-zone defender: {}", result.diagnostic());
            }
        }
        return advanced;
    }

    private boolean allowsSpawn(Defence zone, Vec3 point) {
        return zone.polygon.contains(point.x, point.z)
                && level.isPositionEntityTicking(BlockPos.containing(point))
                && level.players().stream().noneMatch(player -> canAttack(zone, player) && player.distanceToSqr(point) < 100);
    }

    private boolean canAttack(Defence zone, ServerPlayer player) {
        return player.serverLevel() == level && player.isAlive() && !player.isCreative() && !player.isSpectator()
                && !(player instanceof FakePlayer) && zone.polygon.contains(player.getX(), player.getZ());
    }

    @SubscribeEvent
    public static void drops(LivingDropsEvent event) {
        var run = active;
        var npc = event.getEntity();
        if (run == null || npc.level() != run.level) return;
        for (var entry : run.zones.entrySet()) {
            Defence zone=entry.getValue();
            if (!zone.defenders.contains(npc.getUUID()) || !TacticalNpcWorldApi.isOwnedBy(npc, zone.encounter)) continue;
            if (!zone.defenders.remove(npc.getUUID())) return;
            BanditLoot.drop(event,zone.encounter,entry.getKey()==MapDistrict.PIER?BanditLoot.Reward.PIER:BanditLoot.Reward.FACTORY);
            return;
        }
    }

    private int remaining(MapDistrict district) {
        var zone = zones.get(district);
        return zone == null ? -1 : zone.cadence.remaining(level.getGameTime());
    }

    private MapNetwork.WaveTimers timers() {
        com.makar.utopia.Performance.Snapshot.WAVES.built();
        return new MapNetwork.WaveTimers(remaining(MapDistrict.PIER), remaining(MapDistrict.FACTORY));
    }

    private void sync() {
        var timers = timers();
        for (ServerPlayer player : level.getServer().getPlayerList().getPlayers()) MapNetwork.sendWaves(player, timers);
    }

    @SubscribeEvent
    public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (active != null && event.getEntity() instanceof ServerPlayer player) {
            MapNetwork.sendWaves(player, active.timers());
        }
    }

    @SubscribeEvent
    public static void stopping(ServerStoppingEvent event) {
        var run = active;
        active = null;
        if (run == null) return;
        for (Defence zone : run.zones.values()) {
            for (UUID id : zone.defenders) TacticalNpcWorldApi.remove(run.level, zone.encounter, id);
        }
    }
}
