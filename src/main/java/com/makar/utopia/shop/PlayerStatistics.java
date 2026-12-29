package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.persistence.player.PlayerStatisticsData;
import com.makar.utopia.persistence.player.PlayerStatisticsData.Key;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import java.util.*;
import static com.makar.utopia.persistence.player.PlayerStatisticsData.*;
import static com.makar.utopia.persistence.player.PlayerStatisticsData.Key.*;

/** Server thread. Gameplay transaction counters live only in candidate journals. Runtime observations
 * merge at successful saves; no disk I/O here, and a failed commit never consumes a delta. */
@Mod.EventBusSubscriber(modid=Utopia.MOD_ID)
public final class PlayerStatistics {
    private PlayerStatistics(){}
    private static final Map<UUID,Session> sessions=new HashMap<>();
    private static final Set<Entity> observedDeaths=Collections.newSetFromMap(new WeakHashMap<>());
    private static final class Session {
        ServerPlayer player;
        final long started;
        final EnumMap<Key,Long> delta=new EnumMap<>(Key.class);
        long life,best;
        boolean dirty=true;
        Session(ServerPlayer p,Map<Key,Long> saved,long now){player=p;started=now;life=get(saved,LIFE_TICKS);best=get(saved,BEST_LIFE_TICKS);increment(delta,SESSIONS,1);}
        void add(Key k,long n){increment(delta,k,n);dirty=true;}
    }
    private static Session session(ServerPlayer p){var s=sessions.get(p.getUUID());return s!=null&&s.player==p?s:null;}
    private static boolean eligible(ServerPlayer p){return p!=null&&p.server.isSameThread()&&!(p instanceof FakePlayer)&&!p.isCreative()&&!p.isSpectator()&&!StaffMode.active(p)&&session(p)!=null;}
    static Map<Key,Long> read(CompoundTag journal){
        if(!journal.contains(TAG))return new EnumMap<>(Key.class);
        if(!journal.contains(TAG,Tag.TAG_COMPOUND))throw new IllegalArgumentException("Invalid statistics tag");
        var raw=journal.getCompound(TAG);var fields=new HashMap<String,Long>();
        for(String key:raw.getAllKeys()){if(!raw.contains(key,Tag.TAG_LONG))throw new IllegalArgumentException("Invalid statistic type");fields.put(key,raw.getLong(key));}
        return PlayerStatisticsData.decode(fields);
    }
    private static void write(CompoundTag j,Map<Key,Long> values){var tag=new CompoundTag();values.forEach((k,v)->tag.putLong(k.name(),v));j.put(TAG,tag);}
    static void start(ServerPlayer p,CompoundTag j){if(sessions.containsKey(p.getUUID()))throw new IllegalStateException("Duplicate statistics session");sessions.put(p.getUUID(),new Session(p,read(j),System.currentTimeMillis()));}
    static void rebind(ServerPlayer old,ServerPlayer replacement){var s=session(old);if(s!=null)s.player=replacement;}
    static void stop(ServerPlayer p){var s=session(p);if(s!=null)sessions.remove(p.getUUID());}
    static void clear(){sessions.clear();observedDeaths.clear();}
    static boolean dirty(ServerPlayer p){var s=session(p);return s!=null&&s.dirty;}
    static void committed(ServerPlayer p){var s=session(p);if(s!=null){s.delta.clear();s.dirty=false;}}
    /** Candidate only; callers may retry with exactly the same committed base. */
    static CompoundTag merge(ServerPlayer p,CompoundTag candidate){
        var s=session(p);var j=candidate.copy();if(s==null||!s.dirty)return j;
        var values=read(j);begin(values,s.started);values.put(SINCE,Math.min(get(values,SINCE),s.started));
        values.putIfAbsent(FIRST_SEEN,s.started);
        values.put(LAST_SEEN,Math.max(Math.max(s.started,System.currentTimeMillis()),get(values,LAST_SEEN)));
        s.delta.forEach((k,v)->increment(values,k,v));values.put(LIFE_TICKS,s.life);values.put(BEST_LIFE_TICKS,s.best);
        write(j,values);return j;
    }
    static void record(CompoundTag candidate,Key k,long n){
        if(!PlayerWallet.jsonActive()||n==0)return;
        var m=read(candidate);begin(m,System.currentTimeMillis());increment(m,k,n);write(candidate,m);
    }
    static void balance(CompoundTag j,long before,long after){record(j,GAME_IN,balanceIn(before,after));record(j,GAME_OUT,balanceOut(before,after));}
    static void station(CompoundTag j,Shop.Station station,boolean buy,long cents){record(j,Key.valueOf(station.name()+(buy?"_BUY_CENTS":"_SELL_CENTS")),cents);}
    static void outcome(CompoundTag j,ContractOutcome outcome){record(j,switch(outcome){
        case SUCCESS,DELIVERY,POOR_REPORT -> CONTRACT_SUCCESS;
        case CANCELLED -> CONTRACT_CANCELLED;case EXPIRED -> CONTRACT_EXPIRED;case FAILURE -> CONTRACT_FAILURE;
        case BETRAYAL,ALTERNATIVE -> CONTRACT_ALTERNATIVE;},1);}
    public static void crateOpened(ServerPlayer p){if(eligible(p))session(p).add(CRATES,1);}
    @SubscribeEvent public static void tick(TickEvent.PlayerTickEvent e){
        if(e.phase!=TickEvent.Phase.END||!(e.player instanceof ServerPlayer p)||!eligible(p)||PersistenceRuntime.poisoned())return;
        var s=session(p);s.add(PLAY_TICKS,1);if(p.isAlive()){s.life=PlayerStatisticsData.add(s.life,1);s.best=Math.max(s.best,s.life);}
    }
    private static Entity owner(Entity e){if(e instanceof Projectile p&&p.getOwner()!=null)return p.getOwner();if(e instanceof OwnableEntity o&&o.getOwner()!=null)return o.getOwner();return e;}
    private static Key npcRole(Entity e){if(e==null||e instanceof ServerPlayer)return null;return switch(e.getPersistentData().getString("utopiaDeathRole")){
        case "BANDIT" -> BANDIT_KILLS;case "PIER" -> PIER_KILLS;case "FACTORY" -> FACTORY_KILLS;case "NORTH" -> NORTH_KILLS;default -> null;};}
    private static Key cause(LivingDeathEvent e){
        String id=e.getSource().typeHolder().unwrapKey().map(k->k.location().getPath()).orElse("");
        return switch(id){case "fall","stalagmite" -> DEATH_FALL;case "in_fire","on_fire","campfire","lava","hot_floor" -> DEATH_FIRE;
            case "drown" -> DEATH_DROWN;case "starve" -> DEATH_HUNGER;case "explosion","player_explosion","bad_respawn_point" -> DEATH_EXPLOSION;default -> DEATH_MISC;};
    }
    @SubscribeEvent(priority=EventPriority.LOWEST) public static void death(LivingDeathEvent e){
        var victim=e.getEntity();if(victim.level().isClientSide||PersistenceRuntime.poisoned()||!PlayerWallet.jsonActive()||e.isCanceled())return;
        var killer=owner(e.getSource().getEntity());if(killer==null)killer=owner(e.getSource().getDirectEntity());
        boolean playerVictim=victim instanceof ServerPlayer p&&eligible(p);
        Key role=npcRole(victim);boolean playerKiller=killer instanceof ServerPlayer p&&eligible(p)&&killer!=victim;
        if(!playerVictim&&!(playerKiller&&role!=null))return;
        if(!observedDeaths.add(victim))return;
        if(playerVictim){var s=session((ServerPlayer)victim);s.add(DEATHS,1);var reason=playerKiller?DEATH_PVP:npcRole(killer)!=null?DEATH_NPC:DEATH_OTHER;s.add(reason,1);if(reason==DEATH_OTHER)s.add(cause(e),1);s.life=0;}
        if(playerKiller){var s=session((ServerPlayer)killer);if(playerVictim)s.add(PVP_KILLS,1);else if(role!=null)s.add(role,1);}
    }
    static Map<Key,Long> observed(ServerPlayer p,CompoundTag j){return read(p==null?j:merge(p,j));}
}
