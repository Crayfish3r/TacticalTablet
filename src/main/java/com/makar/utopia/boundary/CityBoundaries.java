package com.makar.utopia.boundary;

import com.makar.utopia.Performance;

import com.makar.utopia.Utopia;
import com.makar.utopia.shop.PersistenceRuntime;
import com.makar.utopia.crate.CrateDrops;
import com.makar.utopia.network.MapNetwork;
import com.makar.utopia.survival.Supplies;
import com.makar.utopia.shop.NewPlayerExperience;
import com.makar.utopia.tutorial.NewPlayerRules;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.TraceableEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.CommandEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Server-thread ownership of the city rules and connected-player state. */
@Mod.EventBusSubscriber(modid = Utopia.MOD_ID)
public final class CityBoundaries {
    private static final LevelResource SERVER_CONFIG_DIRECTORY = new LevelResource("serverconfig");
    private static final String PVP_VISIT = "utopiaPvpVisit";
    private static final String PENDING_HILL_SPAWN = "utopiaPendingHillSpawn";
    private static final String PENDING_DEATH_KIT = "utopiaPendingDeathKit";
    private static final int HILL_SPAWN_SEARCH_LIMIT = 48;
    private static final java.util.List<BlockPos> SAFE_SPAWNS=java.util.List.of(
            new BlockPos(35,84,29),new BlockPos(43,84,35),new BlockPos(42,84,19),
            new BlockPos(46,84,45),new BlockPos(41,84,44),new BlockPos(41,84,41));
    private static final Map<UUID, Presence> PLAYERS = new HashMap<>();
    private static LesetskConfig config;
    private static ResourceKey<Level> cityDimension;
    private static MapNetwork.Geometry geometry;
    private static long startedAt;
    private static boolean runningAdminDamage;

    private record AdminDamage(Command<CommandSourceStack> command) implements Command<CommandSourceStack> {
        @Override
        public int run(CommandContext<CommandSourceStack> execution) throws CommandSyntaxException {
            boolean previous = runningAdminDamage;
            runningAdminDamage = true;
            try {
                return command.run(execution);
            } finally {
                runningAdminDamage = previous;
            }
        }
    }

    private static final class Presence {
        private final ZoneTimers timers;
        private Vec3 lastSafe;
        private Vec3 reserved;
        private int spawnRetry;
        private CityZone sentZone;
        private boolean sentTimedExhausted, sentCombat;
        private long sentCombatUntil, nextCombatSync;
        private int lastCombatTick=-1;
        private MapNetwork.Incident sentIncident;

        private Presence(ZoneTimers timers) {
            this.timers = timers;
        }
    }

    private CityBoundaries() { }

    public static boolean isLesetsk(ServerLevel level) {
        return level.dimension().equals(cityDimension);
    }

    public static boolean inLesetsk(ServerPlayer player) {
        return config!=null && isLesetsk(player.serverLevel()) && insideCity(player.position());
    }

    @SubscribeEvent
    public static void start(ServerStartingEvent event) {
        LesetskConfig loaded = LesetskConfig.load(event.getServer().getWorldPath(SERVER_CONFIG_DIRECTORY));
        ResourceKey<Level> dimension = ResourceKey.create(Registries.DIMENSION, loaded.dimension());
        ServerLevel level = event.getServer().getLevel(dimension);
        if (level == null) {
            throw new IllegalStateException("Utopia dimension " + loaded.dimension() + " does not exist in this world");
        }
        for (BlockPos spot : loaded.portLootSpots()) {
            if (level.isOutsideBuildHeight(spot)) {
                throw new IllegalStateException(LesetskConfig.FILE_NAME + " portLootSpots position is outside the build height of "
                        + loaded.dimension() + ": " + spot.toShortString());
            }
        }
        level.getGameRules().getRule(net.minecraft.world.level.GameRules.RULE_SHOWDEATHMESSAGES)
                .set(false,event.getServer());
        config = loaded;
        cityDimension = dimension;
        geometry = new MapNetwork.Geometry(loaded.dimension(), loaded.perimeter(), loaded.hill(), loaded.port(), loaded.districts());
        CrateDrops.start(level, geometry);
        startedAt = System.nanoTime();
        Utopia.LOGGER.info("Utopia city boundaries loaded for {}", loaded.dimension());
    }

    @SubscribeEvent
    public static void stopping(ServerStoppingEvent event) {
        if (config == null || PersistenceRuntime.poisoned()) return;
        long now = clock();
        for (ServerPlayer player : event.getServer().getPlayerList().getPlayers()) {
            Presence presence = PLAYERS.get(player.getUUID());
            if (presence != null && PersistenceRuntime.sessionReady(player)) {
                presence.timers.observe(now, zoneAt(player));
                saveVisit(player, presence.timers);
            }
        }
    }

    @SubscribeEvent
    public static void stop(ServerStoppedEvent event) {
        PLAYERS.clear();
        config = null;
        cityDimension = null;
        geometry = null;
    }

    @SubscribeEvent
    public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || config == null || !PersistenceRuntime.sessionReady(player)) return;
        long now = clock();
        Presence presence = new Presence(new ZoneTimers(now));
        resumeVisit(player,presence.timers,now);
        PLAYERS.put(player.getUUID(), presence);
        if ((PersistenceRuntime.boundary(player).getBoolean(PENDING_HILL_SPAWN) || firstJoin(player))
                && !spawnOnHill(player, presence)) return;
        beginVisit(player, presence, clock());
    }

    private static void beginVisit(ServerPlayer player, Presence presence, long now) {
        if (!observeWithBoundary(player, presence, now)) return;
        MapNetwork.arrived(player);
        MapNetwork.sendGeometry(player, geometry, status(presence.timers));
        presence.sentIncident=null;
        markSent(presence);
        saveVisit(player, presence.timers);
    }

    @SubscribeEvent
    public static void respawn(PlayerEvent.PlayerRespawnEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || config == null || !PersistenceRuntime.sessionReady(player)) return;
        Presence presence = PLAYERS.get(player.getUUID());
        long now = clock();
        if (!event.isEndConquered()) {
            if (presence != null) {
                presence.lastSafe = null;
                presence.spawnRetry = 0;
                presence.timers.clearCombat();
                presence.timers.observe(now, CityZone.OUTSIDE);
            }
            // PlayerList fires this event before the connection switches to the new ServerPlayer.
            // Keep the request on the new player so even a disconnect before tick one is recoverable.
            if (presence!=null) saveVisit(player,presence.timers);
            PersistenceRuntime.boundary(player).putBoolean(PENDING_HILL_SPAWN, true);
            PersistenceRuntime.boundary(player).putBoolean(PENDING_DEATH_KIT, true);
            PersistenceRuntime.flushBoundary(player);
            return;
        }
        if (presence == null) return;
        if (!observeWithBoundary(player, presence, now)) return;
        synchronize(player, presence, true);
    }

    @SubscribeEvent
    public static void dimensionChanged(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !PersistenceRuntime.sessionReady(player)) return;
        if (PersistenceRuntime.boundary(player).getBoolean(PENDING_HILL_SPAWN)) return;
        Presence presence = PLAYERS.get(player.getUUID());
        if (presence != null && observeWithBoundary(player, presence, clock())) synchronize(player, presence, true);
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        Presence presence = PLAYERS.remove(player.getUUID());
        if (presence == null || !PersistenceRuntime.sessionReady(player)) return;
        ZoneTimers timers = presence.timers;
        timers.observe(clock(), zoneAt(player));
        saveVisit(player, timers);
    }

    @SubscribeEvent
    public static void tick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player) || !PersistenceRuntime.sessionReady(player)) return;
        long perfTick = Performance.Time.BOUNDARY_TICK.start();
        try {
        Presence presence = PLAYERS.get(player.getUUID());
        if (presence == null) return;
        if (PersistenceRuntime.boundary(player).getBoolean(PENDING_HILL_SPAWN)) {
            if (!player.isAlive() || player.connection.player != player) return;
            if (presence.spawnRetry > 0) {
                presence.spawnRetry--;
                return;
            }
            if (spawnOnHill(player, presence)) beginVisit(player, presence, clock());
            return;
        }
        if (!observeWithBoundary(player, presence, clock())) return;
        if(PersistenceRuntime.active()&&player.tickCount%100==0&&player.isAlive()&&insideHill(player.serverLevel(),player.getX(),player.getZ())&&PersistenceRuntime.boundary(player).getBoolean(PENDING_DEATH_KIT))PersistenceRuntime.finishHillSpawn(player);
        synchronize(player, presence, false);
        } finally { Performance.Time.BOUNDARY_TICK.end(perfTick); }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void death(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        Presence presence = PLAYERS.get(player.getUUID());
        if (presence == null) return;
        if (!player.server.isHardcore()) {
            MapNetwork.died(player,DeathCause.describe(player,event.getSource()));
            // Supply vanilla with the final destination before it constructs the replacement player.
            var level=player.server.getLevel(cityDimension);
            presence.reserved=preferredSpawn(level,player);
            if (presence.reserved!=null)
                player.setRespawnPosition(cityDimension,BlockPos.containing(presence.reserved),0,true,false);
        }
        presence.timers.clearCombat();
        presence.timers.observe(clock(), CityZone.OUTSIDE);
        synchronize(player, presence, false);
    }

    private static boolean bypass(DamageSource source) {
        return config==null || runningAdminDamage || source.is(DamageTypes.GENERIC_KILL);
    }

    private static ServerPlayer owner(DamageSource source) {
        var attacker=playerOwner(source.getEntity());
        return attacker!=null?attacker:playerOwner(source.getDirectEntity());
    }

    // All damage stages use the same live decision. Only final positive damage tags combat.
    private static boolean blocked(ServerPlayer attacker,ServerPlayer victim) {
        if (attacker==null || attacker==victim || victim.isCreative()) return false;
        if (com.makar.utopia.shop.StaffMode.active(attacker) || com.makar.utopia.shop.StaffMode.active(victim)
                || com.makar.utopia.shop.People.friends(victim,attacker)) return true;
        if (attacker.isCreative()) return false;
        if (attacker.isSpectator() || victim.isSpectator() || attacker.serverLevel()!=victim.serverLevel()
                || !PersistenceRuntime.sessionReady(attacker) || !PersistenceRuntime.sessionReady(victim)
                || newPlayerPvp(attacker,victim)) return true;
        long now=clock();
        boolean from=pvpProtected(attacker,now);
        boolean to=pvpProtected(victim,now);
        return from || to;
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void combatDamage(net.minecraftforge.event.entity.living.LivingDamageEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer victim) || bypass(event.getSource())) return;
        var attacker=owner(event.getSource());
        if (blocked(attacker,victim)) { event.setCanceled(true); return; }
        if (attacker==null || attacker==victim || attacker.isCreative() || victim.isCreative()
                || !(event.getAmount()>0) || !isLesetsk(victim.serverLevel())) return;
        long now=clock();
        tagCombat(attacker,now);
        tagCombat(victim,now);
    }

    private static void tagCombat(ServerPlayer player,long now) {
        var presence=PLAYERS.get(player.getUUID());
        // TaCZ can report both armor and normal damage within one server tick.
        int tick=player.server.getTickCount();
        if (presence.lastCombatTick==tick && presence.timers.inCombat()) return;
        presence.lastCombatTick=tick;
        presence.timers.tagCombat(now);
        synchronize(player,presence,false);
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void damage(LivingAttackEvent event) {
        var source=event.getSource();
        if (!(event.getEntity() instanceof ServerPlayer player) || bypass(source) || player.isCreative()) return;
        var attacker=owner(source);
        if (blocked(attacker,player) || attacker==null && zoneAt(player).sanctuary()
                && !source.is(DamageTypes.STARVE) && !source.is(DamageTypes.FALL)
                && !source.is(Supplies.ALCOHOL_OVERDOSE)) event.setCanceled(true);
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void explosion(net.minecraftforge.event.level.ExplosionEvent.Detonate event) {
        if (!(event.getLevel() instanceof ServerLevel) || bypass(event.getExplosion().getDamageSource())) return;
        var blast=event.getExplosion();
        var attacker=owner(blast.getDamageSource());
        if (attacker==null) attacker=playerOwner(blast.getDirectSourceEntity());
        if (attacker==null) attacker=playerOwner(blast.getIndirectSourceEntity());
        if (attacker==null) return;
        var shooter=attacker;
        event.getAffectedEntities().removeIf(e->e instanceof ServerPlayer target && blocked(shooter,target));
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void impact(net.minecraftforge.event.entity.ProjectileImpactEvent event) {
        if (config!=null && !runningAdminDamage && event.getRayTraceResult() instanceof net.minecraft.world.phys.EntityHitResult hit
                && hit.getEntity() instanceof ServerPlayer victim && blocked(playerOwner(event.getProjectile()),victim))
            event.setImpactResult(net.minecraftforge.event.entity.ProjectileImpactEvent.ImpactResult.SKIP_ENTITY);
    }

    /** Loaded only when TaCZ is installed. Pre precedes ignition and both damage parts. */
    public static final class GunProtection {
        @SubscribeEvent(priority=EventPriority.HIGHEST)
        public static void beforeHit(com.tacz.guns.api.event.common.EntityHurtByGunEvent.Pre event) {
            if (config==null || runningAdminDamage || !(event.getHurtEntity() instanceof ServerPlayer victim)) return;
            var shooter=playerOwner(event.getAttacker());
            if (blocked(shooter!=null?shooter:playerOwner(event.getBullet()),victim)) event.setCanceled(true);
        }
    }

    private static boolean newPlayerPvp(ServerPlayer attacker,ServerPlayer victim) {
        if (!NewPlayerRules.pvpBlocked(NewPlayerExperience.protectedPlayer(attacker),NewPlayerExperience.protectedPlayer(victim))) return false;
        NewPlayerExperience.hint(attacker,NewPlayerExperience.PROTECTED);
        return true;
    }

    private static boolean tacticalNpc(Entity entity) {
        if (NewPlayerNpcCompat.isNpc(entity)) return true;
        if (entity instanceof Projectile projectile) return NewPlayerNpcCompat.isNpc(projectile.getOwner());
        return entity instanceof OwnableEntity owned && NewPlayerNpcCompat.isNpc(owned.getOwner());
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void incidentAttack(LivingAttackEvent event) {
        if (runningAdminDamage || event.getSource().is(DamageTypes.GENERIC_KILL)
                || !(event.getEntity().level() instanceof ServerLevel level) || !isLesetsk(level)
                || !Incidents.eventNpc(event.getEntity())) return;
        var source=event.getSource();
        ServerPlayer attacker=owner(source);
        if (attacker!=null && !attacker.isCreative() && !NewPlayerExperience.canStart(attacker)) {
            event.setCanceled(true); NewPlayerExperience.hint(attacker,NewPlayerExperience.LOCKED);
        }
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void onboardingHurt(LivingHurtEvent event) {
        var source=event.getSource();
        if (bypass(source) || !(event.getEntity().level() instanceof ServerLevel level)) return;
        ServerPlayer attacker=owner(source);
        if (event.getEntity() instanceof ServerPlayer player && blocked(attacker,player)) {
            event.setCanceled(true);
            return;
        }
        if (!isLesetsk(level)) return;
        if (event.getEntity() instanceof ServerPlayer victim) {
            if (attacker==null && (tacticalNpc(source.getEntity()) || tacticalNpc(source.getDirectEntity()))
                    && NewPlayerExperience.protectedPlayer(victim))
                event.setAmount(NewPlayerRules.npcDamage(event.getAmount(),true));
        } else if (attacker!=null && !attacker.isCreative() && NewPlayerNpcCompat.isNpc(event.getEntity())) {
            if (Incidents.eventNpc(event.getEntity()) && !NewPlayerExperience.canStart(attacker)) {
                event.setCanceled(true); NewPlayerExperience.hint(attacker,NewPlayerExperience.LOCKED);
            } else if (NewPlayerExperience.protectedPlayer(attacker))
                event.setAmount(NewPlayerRules.npcDamage(event.getAmount(),true));
        }
    }

    private static ServerPlayer playerOwner(Entity entity) {
        for (int depth=0;entity!=null && depth<8;depth++) {
            if (entity instanceof ServerPlayer player) return player;
            if (entity instanceof TraceableEntity traced) entity=traced.getOwner();
            else if (entity instanceof OwnableEntity owned) entity=owned.getOwner();
            else break;
        }
        return null;
    }

    private static boolean pvpProtected(ServerPlayer player,long now) {
        var presence=PLAYERS.get(player.getUUID());
        if (presence==null) return true;
        presence.timers.observe(now,zoneAt(player));
        return presence.timers.protectedNow();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void adminDamage(CommandEvent event) {
        // Scope the exception to vanilla /damage's authorized execution. Vanilla resolves its target once.
        var context = event.getParseResults().getContext();
        var root = context.getDispatcher().getRoot().getChild("damage");
        if (root == null) return;
        while (context.getChild() != null) context = context.getChild();
        var command = context.getCommand();
        if (command != null && !(command instanceof AdminDamage) && !context.getNodes().isEmpty()
                && context.getNodes().get(0).getNode() == root) {
            context.withCommand(new AdminDamage(command));
        }
    }

    private static long clock() {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
    }

    public static void afterTeleport(ServerPlayer player) {
        if (!player.server.isSameThread() || config==null) return;
        var presence=PLAYERS.get(player.getUUID());
        if (presence!=null && PersistenceRuntime.sessionReady(player) && player.isAlive())
            presence.timers.observe(clock(),zoneAt(player));
    }

    private static boolean observeWithBoundary(ServerPlayer player, Presence presence, long now) {
        CityZone zone = zoneAt(player);
        presence.timers.observe(now, zone);
        if (player.isAlive() && !enforce(player, presence)) return false;
        // The hard perimeter can move a player straight back into a different zone.
        if (zone == CityZone.OUTSIDE) presence.timers.observe(clock(), zoneAt(player));
        return true;
    }

    private static void resumeVisit(ServerPlayer player, ZoneTimers timers,long now) {
        var visit=PersistenceRuntime.boundary(player).getCompound(PVP_VISIT);
        if (visit.isEmpty()) return;
        int combat=visit.getInt("CombatRemaining");
        boolean moved=!cityDimension.location().toString().equals(visit.getString("Dimension"));
        if (visit.contains("Spent",Tag.TAG_INT)) {
            timers.resume(visit.getInt("Spent"),moved || visit.getBoolean("Locked"),combat,now);
            return;
        }
        // Old visits counted down from 10 or 5 minutes. Preserve elapsed time across upgrades.
        int oldLimit=switch (visit.getString("Zone")) {
            case "NEUTRAL" -> 600_000;
            case "PORT","TISHINA" -> 300_000;
            default -> 0;
        };
        int left=Math.max(0,Math.min(oldLimit,visit.getInt("Remaining")));
        int spent=oldLimit-left;
        timers.resume(spent,moved || left==0 || spent>=(oldLimit==600_000
                ?CityZone.NEUTRAL_PROTECTION_MILLIS:CityZone.TIMED_PROTECTION_MILLIS),combat,now);
    }

    private static void saveVisit(ServerPlayer player, ZoneTimers timers) {
        var data=PersistenceRuntime.boundary(player);
        var visit=data.getCompound(PVP_VISIT);
        if (!visit.contains("Spent",Tag.TAG_INT)) {
            visit.putString("Dimension",cityDimension.location().toString());
            visit.remove("NoticePending");
            data.put(PVP_VISIT,visit);
        }
        if (!timers.zone().name().equals(visit.getString("Zone"))) visit.putString("Zone",timers.zone().name());
        if (!visit.contains("Spent") || visit.getInt("Spent")!=timers.spent()) visit.putInt("Spent",timers.spent());
        if (visit.getBoolean("Locked")!=timers.locked()) visit.putBoolean("Locked",timers.locked());
        if (visit.getInt("Remaining")!=timers.remaining()) visit.putInt("Remaining",timers.remaining());
        int combat=timers.combatRemaining(clock());
        if (visit.getInt("CombatRemaining")!=combat) visit.putInt("CombatRemaining",combat);
    }

    private static boolean enforce(ServerPlayer player, Presence presence) {
        long perfStarted = Performance.Time.BOUNDARY_ENFORCE.start();
        try {
            ServerLevel level = player.serverLevel();
            if (player.isCreative() || !level.dimension().equals(cityDimension)) return true;
            Vec3 position = player.position();
            if (insideCity(position)) {
                if (player.onGround() && !player.isPassenger() && !position.equals(presence.lastSafe)
                        && isSafe(level, player, position, false)) {
                    presence.lastSafe = position;
                }
                return true;
            }

            Vec3 destination = presence.lastSafe;
            if (destination == null || !isSafe(level, player, destination, true)) {
                destination = fallback(level, player);
            }
            if (destination == null) {
                Utopia.LOGGER.error("No safe Utopia return point for {} at {} in {}. Check {} or world spawn.",
                        player.getGameProfile().getName(), position, cityDimension.location(), LesetskConfig.FILE_NAME);
                player.connection.disconnect(Component.translatable("disconnect.utopia.no_safe_return"));
                return false;
            }

            player.stopRiding();
            player.setDeltaMovement(Vec3.ZERO);
            player.fallDistance = 0;
            player.connection.teleport(destination.x, destination.y, destination.z, player.getYRot(), player.getXRot());
            Performance.Counter.BOUNDARY_RETURNS.inc();
            player.connection.resetPosition();
            presence.lastSafe = destination;
            return true;
        } finally { Performance.Time.BOUNDARY_ENFORCE.end(perfStarted); }
    }

    private static boolean firstJoin(ServerPlayer player) {
        var server = player.serverLevel().getServer();
        if (server.isSingleplayerOwner(player.getGameProfile()) && server.getWorldData().getLoadedPlayerTag() != null) {
            return false;
        }
        var directory = server.getWorldPath(LevelResource.PLAYER_DATA_DIR);
        String file = player.getStringUUID() + ".dat";
        return Files.notExists(directory.resolve(file)) && Files.notExists(directory.resolve(file + "_old"));
    }

    private static boolean spawnOnHill(ServerPlayer player, Presence presence) {
        ServerLevel level = player.serverLevel().getServer().getLevel(cityDimension);
        PersistenceRuntime.boundary(player).putBoolean(PENDING_HILL_SPAWN, true);
        Vec3 destination=presence.reserved;
        presence.reserved=null;
        if (destination==null || !isSafe(level,player,destination,true)) destination=preferredSpawn(level,player);
        if (destination==null) {
            Utopia.LOGGER.warn("All designated Hill spawns obstructed. Trying checked Hill fallback.");
            destination=hillSpawn(level,player);
        }
        if (destination != null) {
            player.setDeltaMovement(Vec3.ZERO);
            player.fallDistance = 0;
            if (player.serverLevel()!=level || player.distanceToSqr(destination)>0.01)
                player.teleportTo(level,destination.x,destination.y,destination.z,player.getYRot(),player.getXRot());
        }
        if (destination == null || player.serverLevel() != level || !insideHill(level, player.getX(), player.getZ())) {
            presence.spawnRetry = 100;
            Utopia.LOGGER.warn("Retrying Hill spawn for {} in 5s. Destination: {}. Check {}.",
                    player.getGameProfile().getName(), destination, LesetskConfig.FILE_NAME);
            return false;
        }
        player.connection.resetPosition();
        presence.lastSafe = destination;
        if(PersistenceRuntime.active())PersistenceRuntime.finishHillSpawn(player);
        else{
            PersistenceRuntime.boundary(player).remove(PENDING_HILL_SPAWN);
            if (PersistenceRuntime.boundary(player).getBoolean(PENDING_DEATH_KIT)) {
                PersistenceRuntime.boundary(player).remove(PENDING_DEATH_KIT);
                Supplies.grantRespawnKit(player);
            }
        }
        return true;
    }

    private static Vec3 preferredSpawn(ServerLevel level,ServerPlayer player) {
        long perfStarted = Performance.Time.SPAWN_SEARCH.start();
        try {
            var candidates=new java.util.ArrayList<>(SAFE_SPAWNS);
            java.util.Collections.shuffle(candidates);
            Vec3 shared=null;
            for (var point:candidates) {
                // Accept coordinates describing feet or the full floor block immediately underneath.
                for (var pos:java.util.List.of(point,point.above())) {
                    Vec3 dest=Vec3.atBottomCenterOf(pos);
                    if (!insideHill(level,dest.x,dest.z) || !isSafe(level,player,dest,true)) continue;
                    if (shared==null) shared=dest;
                    if (level.players().stream().anyMatch(p->p!=player && p.isAlive() && !p.isSpectator()
                            && p.distanceToSqr(dest)<1.0)) continue;
                    if (PLAYERS.values().stream().noneMatch(p->dest.equals(p.reserved))) return dest;
                }
            }
            // If every safe slot is busy, prefer a known good floor over an unrelated random column.
            return shared;
        } finally { Performance.Time.SPAWN_SEARCH.end(perfStarted); }
    }

    private static Vec3 hillSpawn(ServerLevel level, ServerPlayer player) {
        LesetskConfig.ReturnPoint point = config.returnPoint();
        if (insideHill(level, point.x(), point.z())) {
            Vec3 configured = configuredReturn(level, point);
            if (isSafe(level, player, configured, true)) return configured;
            Vec3 surface = hillSurface(level, player, point.x(), point.z());
            if (surface != null) return surface;
        }

        Vec3 spawn = Vec3.atBottomCenterOf(level.getSharedSpawnPos());
        if (insideHill(level, spawn.x, spawn.z) && isSafe(level, player, spawn, true)) return spawn;

        Polygon hill = config.hill();
        double minZ = hill.vertices().stream().mapToDouble(Polygon.Point::z).min().orElseThrow();
        double maxZ = hill.vertices().stream().mapToDouble(Polygon.Point::z).max().orElseThrow();
        double[] intersections = new double[hill.vertices().size()];
        int[] quarters = {2, 1, 3};
        int remaining = HILL_SPAWN_SEARCH_LIMIT;
        // Sample interior spans from the middle outward, including separate spans of concave polygons.
        for (int row = 0; row <= 16 && remaining > 0; row++) {
            int offset = row % 2 == 0 ? row / 2 : -(row + 1) / 2;
            double z = minZ + (maxZ - minZ) * (9 + offset) / 18;
            int count = hill.scanline(z, intersections);
            for (int span = 0; span < count && remaining > 0; span += 2) {
                double startX = intersections[span];
                double width = intersections[span + 1] - startX;
                for (int quarter : quarters) {
                    if (remaining == 0) break;
                    double x = startX + width * quarter / 4;
                    if (!insideHill(level, x, z)) continue;
                    remaining--;
                    Vec3 surface = hillSurface(level, player, x, z);
                    if (surface != null) return surface;
                }
            }
        }
        return null;
    }

    private static boolean insideHill(ServerLevel level, double x, double z) {
        return config.hill().contains(x, z) && level.getWorldBorder().isWithinBounds(x, z);
    }

    private static Vec3 hillSurface(ServerLevel level, ServerPlayer player, double x, double z) {
        double y = surfaceY(level, x, z);
        Vec3 surface = new Vec3(x, y, z);
        if (isSafe(level, player, surface, true)) return surface;
        // Heightmaps round up to a full block, which leaves space below the feet over bottom slabs.
        Vec3 slab = surface.add(0, -0.5, 0);
        return isSafe(level, player, slab, true) ? slab : null;
    }

    private static Vec3 fallback(ServerLevel level, ServerPlayer player) {
        Vec3 configured = configuredReturn(level, config.returnPoint());
        if (isSafe(level, player, configured, true)) return configured;

        Vec3 spawn = Vec3.atBottomCenterOf(level.getSharedSpawnPos());
        return insideCity(spawn) && isSafe(level, player, spawn, true) ? spawn : null;
    }

    private static Vec3 configuredReturn(ServerLevel level, LesetskConfig.ReturnPoint point) {
        double y = point.y() != null ? point.y() : surfaceY(level, point.x(), point.z());
        return new Vec3(point.x(), y, point.z());
    }

    private static int surfaceY(ServerLevel level, double x, double z) {
        BlockPos column = BlockPos.containing(x, 0, z);
        Performance.Counter.BOUNDARY_CHUNK_REQUESTS.inc();
        long perfChunk = Performance.Time.BOUNDARY_CHUNK_ACCESS.start();
        try {
            return level.getChunkAt(column).getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                    column.getX() & 15, column.getZ() & 15) + 1;
        } finally { Performance.Time.BOUNDARY_CHUNK_ACCESS.end(perfChunk); }
    }

    private static boolean isSafe(ServerLevel level, ServerPlayer player, Vec3 point, boolean loadChunks) {
        long perfStarted = Performance.Time.SAFE_POSITION_CHECK.start();
        try {
            AABB body = player.getDimensions(Pose.STANDING).makeBoundingBox(point);
            if (body.minY <= level.getMinBuildHeight() || body.maxY > level.getMaxBuildHeight()) return false;
            BlockPos min = BlockPos.containing(body.minX, body.minY, body.minZ);
            BlockPos max = BlockPos.containing(body.maxX, body.maxY, body.maxZ);
            if (loadChunks) {
                for (int x = min.getX() >> 4; x <= max.getX() >> 4; x++) {
                    for (int z = min.getZ() >> 4; z <= max.getZ() >> 4; z++) {
                        Performance.Counter.BOUNDARY_CHUNK_REQUESTS.inc();
                        long perfChunk = Performance.Time.BOUNDARY_CHUNK_ACCESS.start();
                        try { level.getChunk(x, z); }
                        finally { Performance.Time.BOUNDARY_CHUNK_ACCESS.end(perfChunk); }
                    }
                }
            } else if (!level.hasChunksAt(min, max)) {
                return false;
            }

            BlockPos below = BlockPos.containing(point.x, point.y - 0.08, point.z);
            BlockState support = level.getBlockState(below);
            if (support.is(Blocks.MAGMA_BLOCK) || support.is(Blocks.CACTUS) || support.is(Blocks.POWDER_SNOW)
                    || support.is(BlockTags.CAMPFIRES)) return false;
            long perfCollision = Performance.Time.SAFE_POSITION_COLLISION.start();
            try {
            if (!level.noCollision(player, body) || level.containsAnyLiquid(body)
                    || level.getBlockState(BlockPos.containing(point)).is(BlockTags.FIRE)) return false;

            // A short probe under the centre checks actual support, including the heights of slabs and stairs.
            AABB feet = new AABB(point.x - 0.1, point.y - 0.08, point.z - 0.1,
                    point.x + 0.1, point.y, point.z + 0.1);
            return level.getBlockCollisions(player, feet).iterator().hasNext();
            } finally { Performance.Time.SAFE_POSITION_COLLISION.end(perfCollision); }
        } finally { Performance.Time.SAFE_POSITION_CHECK.end(perfStarted); }
    }

    /** Observation starts only at a checked Hill position, outside combat. Snapshot zone state
     * before the staff journal checkpoint is committed; never call the respawn kit grant. */
    public static boolean prepareStaffWatch(ServerPlayer player) {
        var presence=PLAYERS.get(player.getUUID());
        if(config==null||presence==null||!isLesetsk(player.serverLevel())||zoneAt(player)!=CityZone.HILL)return false;
        long now=clock();if(presence.timers.combatRemaining(now)>0||!isSafe(player.serverLevel(),player,player.position(),false))return false;
        presence.timers.observe(now,CityZone.HILL);
        presence.timers.interruptRecovery();
        saveVisit(player,presence.timers);
        return true;
    }
    public static Vec3 staffReturnPoint(ServerLevel level,ServerPlayer player,Vec3 origin) {
        if(config==null||!isLesetsk(level))return null;
        if(insideHill(level,origin.x,origin.z)&&isSafe(level,player,origin,true))return origin;
        var safe=preferredSpawn(level,player);return safe==null?hillSpawn(level,player):safe;
    }

    private static boolean insideCity(Vec3 position) {
        return config.perimeter().contains(position.x, position.z);
    }

    private static CityZone zoneAt(ServerPlayer player) {
        if (!player.isAlive()) return CityZone.OUTSIDE;
        CityZone area=zoneAt(player.serverLevel(),player.getX(),player.getZ());
        if (area.gracePeriod()>0 && Incidents.inside(player.serverLevel(),player.getX(),player.getZ()))
            return CityZone.RED;
        return area;
    }

    static boolean allowsBandits(ServerLevel level, double x, double z) {
        return zoneAt(level, x, z) == CityZone.NEUTRAL;
    }

    static boolean isBlackMarket(double x, double z) {
        Polygon market = district(MapDistrict.BLACK_MARKET);
        return market != null && market.contains(x, z);
    }

    static Polygon district(MapDistrict district) {
        return config == null ? null : config.districts().get(district);
    }

    public static String contractArea(ServerLevel level, double x, double z) {
        CityZone area = zoneAt(level, x, z);
        if (area == CityZone.NEUTRAL && isBlackMarket(x, z)) return "MARKET";
        if (area == CityZone.RED) {
            var pier = district(MapDistrict.PIER);
            return pier != null && pier.contains(x, z) ? "PIER" : "FACTORY";
        }
        return area.name();
    }

    private static CityZone zoneAt(ServerLevel level, double x, double z) {
        long perfStarted = Performance.Time.ZONE_LOOKUP.start();
        try {
            if (!isLesetsk(level) || !config.perimeter().contains(x, z)) {
                return CityZone.OUTSIDE;
            }
            if (config.hill().contains(x, z)) return CityZone.HILL;
            if (config.port() != null && config.port().contains(x, z)) return CityZone.PORT;
            for (var entry : config.districts().entrySet()) {
                if (!entry.getValue().contains(x, z)) continue;
                return switch (entry.getKey()) {
                    case TISHINA -> CityZone.TISHINA;
                    case CAMP -> CityZone.CAMP;
                    case PIER, FACTORY -> CityZone.RED;
                    case BLACK_MARKET -> CityZone.NEUTRAL;
                };
            }
            return CityZone.NEUTRAL;
        } finally { Performance.Time.ZONE_LOOKUP.end(perfStarted); }
    }

    static void syncIncident(ServerPlayer player,MapNetwork.Incident info) {
        var presence=PLAYERS.get(player.getUUID());
        if (presence==null || info.equals(presence.sentIncident)) return;
        MapNetwork.sendIncident(player,info);
        presence.sentIncident=info;
    }

    private static void synchronize(ServerPlayer player, Presence presence, boolean force) {
        if (force) presence.sentIncident=null;
        ZoneTimers timers = presence.timers;
        boolean combat=timers.inCombat();
        if (force || presence.sentZone != timers.zone()
                || presence.sentTimedExhausted != (timers.remaining() == 0) || presence.sentCombat!=combat
                || combat && timers.combatUntil()!=presence.sentCombatUntil && clock()>=presence.nextCombatSync) {
            MapNetwork.sendStatus(player, status(timers));
            markSent(presence);
        }
        saveVisit(player, timers);
    }

    private static void markSent(Presence presence) {
        presence.sentZone = presence.timers.zone();
        presence.sentTimedExhausted = presence.timers.remaining() == 0;
        presence.sentCombat=presence.timers.inCombat();
        presence.sentCombatUntil=presence.timers.combatUntil();
        presence.nextCombatSync=clock()+1000;
    }

    private static MapNetwork.Status status(ZoneTimers timers) {
        int combat=timers.combatRemaining(clock());
        var mode=combat>0?MapNetwork.Protection.COMBAT:
                timers.zone().sanctuary()?MapNetwork.Protection.SAFE:
                timers.remaining()>0?MapNetwork.Protection.TIMED:MapNetwork.Protection.PVP;
        return new MapNetwork.Status(timers.zone(),mode,combat>0?combat:timers.remaining());
    }
}
