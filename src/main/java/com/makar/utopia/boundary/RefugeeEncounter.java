package com.makar.utopia.boundary;

import com.makar.utopia.Utopia;
import com.makar.utopia.shop.PlayerOwners;
import com.tacz.guns.api.item.gun.FireMode;
import dev.zuma.tacticalnpc.api.SpawnMemberSpec;
import dev.zuma.tacticalnpc.api.TacticalNpcWorldApi;
import dev.zuma.tacticalnpc.api.WorldNpcSpawnRequest;
import dev.zuma.tacticalnpc.core.NpcDifficulty;
import dev.zuma.tacticalnpc.core.OrderState;
import dev.zuma.tacticalnpc.entity.TacticalNpcEntity;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.living.LivingDropsEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

/** World-side NPC adapter for doc_last_signal. Call only on the server thread.
 * The quest owns the lease, persisted killed mask, retries and cleanup lifecycle.
 * This class does not start quests or spawn anything by itself. */
@Mod.EventBusSubscriber(modid = Utopia.MOD_ID)
public final class RefugeeEncounter {
    public static final BlockPos CENTER = new BlockPos(-121, 52, -478);
    public static final int SEARCH_RADIUS = 100;
    public static final int ALL_KILLED = 0b111;
    public static final List<BlockPos> POSITIONS = List.of(
            new BlockPos(-114, 63, -479),
            new BlockPos(-79, 68, -468),
            new BlockPos(-107, 68, -427));

    private static final String ATTEMPT = "UtopiaRefugeeAttempt";
    private static final String OWNER = "UtopiaRefugeeOwner";
    private static final String SLOT = "UtopiaRefugeeSlot";
    private static final String NPC_TEAM = "utopia_refugee";
    private static final String GLOW_UNTIL = "UtopiaRefugeeGlowUntil";
    private static final String GLOW_PRIOR = "UtopiaRefugeeGlowPrior";
    private static final SpawnMemberSpec ARMS = new SpawnMemberSpec(
            ResourceLocation.fromNamespaceAndPath("tacz", "ak47"),
            TacticalNpcEntity.AmmoPolicy.INFINITE, 0,
            OrderState.Kind.DEFEND_AREA, 48, NpcDifficulty.HARD);

    public record Spawn(UUID npc, String diagnostic) {
        public boolean success() { return npc != null; }
    }

    private RefugeeEncounter() { }

    public static boolean inside(double x, double z) {
        return Math.hypot(x - CENTER.getX(), z - CENTER.getZ()) <= SEARCH_RADIUS;
    }

    /** active must inspect the current authoritative quest state, not a stale journal copy.
     * Caller must not spawn a slot that is killed or already has a live NPC. */
    public static Spawn spawn(ServerLevel level, UUID owner, UUID attempt, int slot,
                              Predicate<ServerPlayer> active) {
        if (owner == null || attempt == null || active == null || slot < 0 || slot >= POSITIONS.size())
            return new Spawn(null, "invalid encounter arguments");
        if (!CityBoundaries.isLesetsk(level)) return new Spawn(null, "wrong dimension");
        var pos = POSITIONS.get(slot);
        if (!level.isPositionEntityTicking(pos)
                || !level.hasChunksAt(pos.offset(-2, -4, -2), pos.offset(2, 4, 2)))
            return new Spawn(null, "spawn chunk not ready");
        var skin = RedZoneWaves.SKINS[slot % RedZoneWaves.SKINS.length];
        var result = TacticalNpcWorldApi.spawn(new WorldNpcSpawnRequest(
                level, Vec3.atBottomCenterOf(pos), level.getRandom().nextFloat() * 360, 0,
                ARMS, FireMode.AUTO, NPC_TEAM, skin, attempt,
                feet -> BlockPos.containing(feet).equals(pos),
                p -> p.serverLevel() == level && PlayerOwners.matches(owner,p)
                        && p.isAlive() && !p.isCreative() && !p.isSpectator()
                        && !(p instanceof FakePlayer) && inside(p.getX(), p.getZ()) && active.test(p),
                false, true));
        if (!result.success()) return new Spawn(null, result.status() + ": " + result.diagnostic());
        if (!(level.getEntity(result.npcId()) instanceof LivingEntity npc)) {
            TacticalNpcWorldApi.remove(level, attempt, result.npcId());
            return new Spawn(null, "spawned entity not available");
        }
        var tag = npc.getPersistentData();
        tag.putUUID(ATTEMPT, attempt);
        PlayerOwners.put(tag,OWNER,owner);
        tag.putInt(SLOT, slot);
        DeathCause.identify(npc, DeathCause.Role.NORTH);
        return new Spawn(npc.getUUID(), "");
    }

    public static int slot(LivingEntity npc, UUID owner, UUID attempt) {
        var tag = npc.getPersistentData();
        if (owner == null || attempt == null || !PlayerOwners.tagMatches(tag,OWNER,owner) || !tag.hasUUID(ATTEMPT)
                || !attempt.equals(tag.getUUID(ATTEMPT))
                || !tag.contains(SLOT) || !TacticalNpcWorldApi.isOwnedBy(npc, attempt)) return -1;
        int slot = tag.getInt(SLOT);
        return slot >= 0 && slot < POSITIONS.size() ? slot : -1;
    }

    /** The caller must additionally compare npc UUID against its recorded slot UUID,
     * and persist the returned mask before advancing to the wreck stage. */
    public static int killedMask(LivingEntity npc, UUID owner, UUID attempt, UUID expectedNpc, int before) {
        int slot = slot(npc, owner, attempt);
        return slot < 0 || !npc.getUUID().equals(expectedNpc) ? before : before | (1 << slot);
    }

    /** Three-second outline. Preserve the NPC's combat team. */
    public static boolean highlight(ServerLevel level, UUID npcId, UUID owner, UUID attempt) {
        if (!(level.getEntity(npcId) instanceof LivingEntity npc) || !npc.isAlive()
                || slot(npc, owner, attempt) < 0) return false;
        var board = level.getScoreboard();
        var team = board.getPlayersTeam(npc.getScoreboardName());
        if (team == null) {
            team = board.getPlayerTeam(NPC_TEAM);
            if (team == null) team = board.addPlayerTeam(NPC_TEAM);
            board.addPlayerToTeam(npc.getScoreboardName(), team);
        }
        // Never recolor a foreign team or change its membership.
        if (NPC_TEAM.equals(team.getName())) team.setColor(ChatFormatting.RED);
        else Utopia.LOGGER.warn("[LastSignal] NPC {} has foreign scoreboard team {}; preserving its color",npcId,team.getName());
        var tag = npc.getPersistentData();
        if (!tag.contains(GLOW_UNTIL)) tag.putBoolean(GLOW_PRIOR,npc.hasGlowingTag());
        tag.putLong(GLOW_UNTIL,level.getGameTime()+60);
        npc.setGlowingTag(true);
        Utopia.LOGGER.info("[LastSignal] GLOW npc={} team={} color={}",npcId,team.getName(),team.getColor());
        return true;
    }

    /** Restore only the flag set by this quest; preserve combat team membership. */
    public static void clearHighlight(ServerLevel level, UUID npcId) {
        if (level.getEntity(npcId) instanceof LivingEntity npc) restoreGlow(npc);
    }

    private static void restoreGlow(LivingEntity npc) {
        var tag = npc.getPersistentData();
        if (!tag.hasUUID(ATTEMPT) || !tag.contains(GLOW_UNTIL)) return;
        npc.setGlowingTag(tag.getBoolean(GLOW_PRIOR));
        tag.remove(GLOW_UNTIL);
        tag.remove(GLOW_PRIOR);
    }

    @SubscribeEvent
    public static void join(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !(event.getEntity() instanceof LivingEntity npc)) return;
        var tag = npc.getPersistentData();
        if (tag.hasUUID(ATTEMPT) && tag.contains(GLOW_UNTIL)
                && level.getGameTime() >= tag.getLong(GLOW_UNTIL)) restoreGlow(npc);
    }

    /** Only the quest's recorded NPC UUID is removed; never search by skin or position. */
    public static void remove(ServerLevel level, UUID attempt, UUID npcId) {
        if (attempt == null || npcId == null) return;
        clearHighlight(level, npcId);
        TacticalNpcWorldApi.remove(level, attempt, npcId);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void drops(LivingDropsEvent event) {
        var npc = event.getEntity();
        if (!(npc.level() instanceof ServerLevel level)) return;
        var tag = npc.getPersistentData();
        if (!tag.hasUUID(ATTEMPT) || !tag.hasUUID(OWNER)
                || slot(npc, tag.getUUID(OWNER), tag.getUUID(ATTEMPT)) < 0) return;
        event.getDrops().clear();
        event.setCanceled(true);
        clearHighlight(level, npc.getUUID());
    }
}
