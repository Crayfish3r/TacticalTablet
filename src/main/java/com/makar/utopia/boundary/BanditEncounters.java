package com.makar.utopia.boundary;

import com.makar.utopia.Utopia;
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
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDropsEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class BanditEncounters {
    private static final String TEAM = "utopia_bandits";
    static final ResourceLocation SKIN = ResourceLocation.fromNamespaceAndPath(
            Utopia.MOD_ID, "textures/entity/npc/street_bandit.png");
    private static final int CHECK_INTERVAL = 20;
    private static final int SPAWN_INTERVAL = 60 * 20;
    private static final int MIN_SPAWN_DISTANCE = 16;
    private static final int MAX_SPAWN_DISTANCE = 48;
    private static final int DESPAWN_DISTANCE = 80;
    private static final int HOME_RANGE = 64;

    private record Sector(boolean market, int x, int z) {
        private static final Sector MARKET = new Sector(true, 0, 0);

        static Sector at(double x, double z) {
            return CityBoundaries.isBlackMarket(x, z) ? MARKET
                    : new Sector(false, (int) Math.floor(x / 64), (int) Math.floor(z / 64));
        }

        int limit() { return market ? 2 : 1; }
        double chance() { return market ? BanditConfig.MARKET_CHANCE.get() : BanditConfig.NEUTRAL_CHANCE.get(); }
    }

    enum Loadout {
        GLOCK("glock_17", FireMode.SEMI),
        UZI("uzi", FireMode.AUTO),
        AA12("aa12", FireMode.SEMI);

        final SpawnMemberSpec spec;
        final FireMode mode;

        Loadout(String gun, FireMode mode) {
            this.mode = mode;
            spec = new SpawnMemberSpec(ResourceLocation.fromNamespaceAndPath("tacz", gun),
                    TacticalNpcEntity.AmmoPolicy.INFINITE, 0, OrderState.Kind.DEFEND_AREA, 40,
                    NpcDifficulty.DEFAULT);
        }
    }

    private record Bandit(Sector sector, Vec3 home) { }

    private final ServerLevel level;
    private final UUID encounter = UUID.randomUUID();
    private final Map<UUID, Bandit> bandits = new HashMap<>();
    private final EnumSet<Loadout> reportedInvalidWeapons = EnumSet.noneOf(Loadout.class);
    private static BanditEncounters active;

    private BanditEncounters(ServerLevel level) {
        this.level = level;
    }

    public static void register() {
        boolean supportedTaCz = ModList.get().getModContainerById("tacz")
                .map(mod -> mod.getModInfo().getVersion().toString())
                .filter(version -> version.equals("1.2.0-hotfix") || version.equals("1.1.8-hotfix2")).isPresent();
        if (!supportedTaCz) {
            Utopia.LOGGER.warn("Utopia bandits disabled: TaCZ 1.2.0-hotfix or 1.1.8-hotfix2 is required");
            return;
        }
        try {
            TacticalNpcWorldApi.class.getMethod("spawn", WorldNpcSpawnRequest.class);
        } catch (ReflectiveOperationException | LinkageError failure) {
            Utopia.LOGGER.warn("Utopia bandits disabled: the installed Tactical NPC lacks the World NPC API", failure);
            return;
        }
        MinecraftForge.EVENT_BUS.register(BanditEncounters.class);
        MinecraftForge.EVENT_BUS.register(RedZoneWaves.class);
        MinecraftForge.EVENT_BUS.register(Incidents.class);
        MinecraftForge.EVENT_BUS.register(AngryCitizen.class);
        MinecraftForge.EVENT_BUS.register(AmbulanceBandit.class);
        MinecraftForge.EVENT_BUS.register(PatrolBandits.class);
        PatrolBandits.enabled=true;
        MinecraftForge.EVENT_BUS.register(HospitalBandits.class);
        HospitalBandits.enabled=true;
        com.makar.utopia.shop.AmbulanceQuest.enabled=true;
        com.makar.utopia.shop.Pressure.enabled=true;
    }

    @SubscribeEvent
    public static void tick(TickEvent.LevelTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.level instanceof ServerLevel level)
                || !CityBoundaries.isLesetsk(level) || level.getGameTime() % CHECK_INTERVAL != 0) return;
        if (!BanditConfig.ENABLED.get()) {
            clear();
            return;
        }
        if (active == null) active = new BanditEncounters(level);
        active.update();
    }

    private void update() {
        List<ServerPlayer> players = level.players().stream().filter(this::canAttack).toList();
        bandits.entrySet().removeIf(entry -> {
            var npc = level.getEntity(entry.getKey());
            if (npc == null || !npc.isAlive()) return true;
            if (!Incidents.inside(level,npc.getX(),npc.getZ()) && CityBoundaries.allowsBandits(level, npc.getX(), npc.getZ())
                    && npc.distanceToSqr(entry.getValue().home()) <= HOME_RANGE * HOME_RANGE
                    && players.stream().anyMatch(player -> npc.distanceToSqr(player) <= DESPAWN_DISTANCE * DESPAWN_DISTANCE)) {
                return false;
            }
            TacticalNpcWorldApi.remove(level, encounter, entry.getKey());
            return true;
        });

        int globalLimit = BanditConfig.GLOBAL_LIMIT.get();
        if (level.getGameTime() % SPAWN_INTERVAL != 0 || bandits.size() >= globalLimit) return;
        Map<Sector, List<ServerPlayer>> occupied = new HashMap<>();
        for (ServerPlayer player : players) {
            Sector sector = Sector.at(player.getX(), player.getZ());
            occupied.computeIfAbsent(sector, unused -> new ArrayList<>()).add(player);
        }
        var random = level.getRandom();
        for (var entry : occupied.entrySet()) {
            if (bandits.size() >= globalLimit) break;
            Sector sector = entry.getKey();
            long count = bandits.values().stream().filter(bandit -> bandit.sector().equals(sector)).count();
            if (count < sector.limit() && random.nextDouble() < sector.chance()) {
                var nearby = entry.getValue();
                trySpawn(sector, nearby.get(random.nextInt(nearby.size())), players);
            }
        }
    }

    private boolean canAttack(ServerPlayer player) {
        return !(player instanceof FakePlayer) && player.serverLevel() == level && player.isAlive()
                && !player.isCreative() && !player.isSpectator()
                && CityBoundaries.allowsBandits(level, player.getX(), player.getZ());
    }

    private void trySpawn(Sector sector, ServerPlayer near, List<ServerPlayer> players) {
        var random = level.getRandom();
        var choices = Loadout.values();
        Loadout loadout = choices[random.nextInt(choices.length)];
        for (int attempt = 0; attempt < 6; attempt++) {
            double angle = random.nextDouble() * (2 * Math.PI);
            double radius = MIN_SPAWN_DISTANCE + 4 + random.nextDouble() * (MAX_SPAWN_DISTANCE - MIN_SPAWN_DISTANCE - 8);
            Vec3 origin = near.position().add(Math.cos(angle) * radius, 0, Math.sin(angle) * radius);
            if (!placementAllowed(sector, origin, near, players)) continue;
            var result = TacticalNpcWorldApi.spawn(new WorldNpcSpawnRequest(level, origin, random.nextFloat() * 360, 0,
                    loadout.spec, loadout.mode, TEAM, SKIN, encounter,
                    feet -> placementAllowed(sector, feet, near, players),
                    player -> BanditConfig.ENABLED.get() && canAttack(player)
                            && player.distanceToSqr(origin) <= HOME_RANGE * HOME_RANGE,
                    false, true));
            if (result.success()) {
                var npc = level.getEntity(result.npcId());
                DeathCause.identify(npc,DeathCause.Role.BANDIT);
                bandits.put(result.npcId(), new Bandit(sector, npc.position()));
                return;
            }
            if (result.status() == WorldNpcSpawnResult.Status.INVALID_WEAPON) {
                if (reportedInvalidWeapons.add(loadout)) {
                    Utopia.LOGGER.warn("Could not equip Utopia bandit: {}", result.diagnostic());
                }
                return;
            }
            if (result.status() != WorldNpcSpawnResult.Status.NO_SPACE
                    && result.status() != WorldNpcSpawnResult.Status.POSITION_DENIED) {
                Utopia.LOGGER.warn("Could not spawn Utopia bandit ({}): {}", result.status(), result.diagnostic());
                return;
            }
        }
    }

    private boolean placementAllowed(Sector sector, Vec3 feet, ServerPlayer near, List<ServerPlayer> players) {
        return !Incidents.inside(level,feet.x,feet.z) && CityBoundaries.allowsBandits(level, feet.x, feet.z) && sector.equals(Sector.at(feet.x, feet.z))
                && level.isPositionEntityTicking(BlockPos.containing(feet))
                && near.distanceToSqr(feet) <= MAX_SPAWN_DISTANCE * MAX_SPAWN_DISTANCE
                && players.stream().noneMatch(player -> player.distanceToSqr(feet) < MIN_SPAWN_DISTANCE * MIN_SPAWN_DISTANCE);
    }

    @SubscribeEvent
    public static void drops(LivingDropsEvent event) {
        var npc = event.getEntity();
        var run = active;
        if (run == null || npc.level() != run.level || !run.bandits.containsKey(npc.getUUID())
                || !TacticalNpcWorldApi.isOwnedBy(npc, run.encounter)) return;
        if (run.bandits.remove(npc.getUUID())==null) return;
        BanditLoot.drop(event, run.encounter, BanditLoot.Reward.BANDIT);
    }

    @SubscribeEvent
    public static void stopping(ServerStoppingEvent event) {
        clear();
    }

    private static void clear() {
        if (active == null) return;
        var run = active;
        active = null;
        run.bandits.keySet().forEach(id -> TacticalNpcWorldApi.remove(run.level, run.encounter, id));
    }
}
