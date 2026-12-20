package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.inventory.InventoryPlan;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.io.IOException;
import java.nio.file.Files;
import java.util.*;
import java.util.function.Supplier;
import com.makar.utopia.shop.TransactionService.Result;

/** Server-thread only. The ledger owns the desired state, the chunk is its physical projection. */
@Mod.EventBusSubscriber(modid=Utopia.MOD_ID)
public final class Antennas {
    static final String ATTEMPT=ContractAttempt.KEY, ID="installation";
    static final int SEARCH_TICKS=36000, PROP_TICKS=3000;
    private static AntennaStore store;
    private static boolean changing;
    private static long retryAt;
    private static final Map<String,Set<UUID>> due=new HashMap<>();

    enum Phase { IDLE, SEARCHING, LOCKED }
    record Site(String dimension,long at) {
        static Site of(ServerLevel level,BlockPos pos) {
            return new Site(level.dimension().location().toString(),pos.asLong());
        }
        BlockPos pos() { return BlockPos.of(at); }
    }

    record Installation(UUID id,UUID owner,Site site,String job,UUID attempt,Phase phase,
                        long ready,long expires,long until,long air,boolean legacy) {
        BlockState block() {
            if (phase==Phase.SEARCHING) return Utopia.ANTENNA.get().defaultBlockState();
            return Utopia.PLACED_ANTENNA.get().defaultBlockState().setValue(FieldBlock.LOCKED,phase==Phase.LOCKED);
        }

        Installation locked(long tick) {
            return new Installation(id,owner,site,job,attempt,Phase.LOCKED,ready,tick+PROP_TICKS,until,air,legacy);
        }

        CompoundTag scan() {
            var scan=new CompoundTag();
            scan.putUUID(ID,id);
            scan.putUUID(ATTEMPT,attempt);
            scan.putString("dimension",site.dimension);
            scan.putLong("at",site.at);
            scan.putString("job",job);
            scan.putLong("air",air);
            scan.putLong("ready",ready);
            return scan;
        }

        boolean current(CompoundTag journal,long now) {
            if (phase!=Phase.SEARCHING || now>=until) return false;
            boolean shared=FieldWork.EVENT.equals(job);
            String key=FieldWork.scanKey(journal,shared);
            if (!scan().equals(journal.getCompound(key))) return false;
            var active=journal.getCompound("active");
            if (shared) return air==FieldWork.event(now) && active.getCompound(job).getLong("event")!=air;
            var run=active.getCompound(job);
            return run.hasUUID(ATTEMPT) && attempt.equals(run.getUUID(ATTEMPT)) && run.getInt("step")==0
                    && !Contracts.expired(Contracts.book.find(job),run,now);
        }
    }

    record Change(Installation put,Site pickup) {}

    static void start(MinecraftServer server) {
        store=new AntennaStore(server);
        retryAt=0;
        var next=store.current().copy();
        long now=System.currentTimeMillis();
        try {
            for (var a:store.current().live().values()) {
                if (a.phase!=Phase.SEARCHING) continue;
                var dir=server.getWorldPath(LevelResource.PLAYER_DATA_DIR);
                if (!PlayerWallet.jsonActive()&&Files.notExists(dir.resolve(a.owner+".dat"))) {
                    Utopia.LOGGER.warn("Discarding orphaned search {} without playerdata for {}",a.id,a.owner);
                    next.live().remove(a.id);
                    continue;
                }
                var journal=PlayerWallet.jsonActive()?PlayerWallet.offlineJournal(a.owner):PlayerWallet.readWallet(dir,a.owner).getCompound("UtopiaContracts");
                if (!a.current(journal,now)) next.live().remove(a.id);
            }
            if (!next.equals(store.current())) store.checkpoint(next);
        } catch (IOException|RuntimeException ex) {
            throw new IllegalStateException("Cannot reconcile antenna owners",ex);
        }
    }

    static void stop() {
        if (store!=null&&!PlayerWallet.jsonActive()) checkpoint(store.current());
        due.clear();
        store=null;
        changing=false;
    }

    private static Installation at(AntennaStore.Snapshot snapshot,Site site) {
        for (var entry:snapshot.live().values()) if (entry.site.equals(site)) return entry;
        return null;
    }

    static Installation find(ServerPlayer p,CompoundTag scan) {
        if (!scan.hasUUID(ID)) return null;
        var a=store.current().live().get(scan.getUUID(ID));
        return a!=null && PlayerOwners.matches(a.owner,p) && a.scan().equals(scan) ? a : null;
    }

    static boolean loaded(ServerLevel level,BlockPos pos) {
        return level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4)!=null;
    }

    private static FieldBlock.Marker marker(ServerLevel level,BlockPos pos) {
        return loaded(level,pos) && level.getBlockState(pos).getBlock() instanceof FieldBlock
                && level.getBlockEntity(pos) instanceof FieldBlock.Marker marker ? marker : null;
    }

    static boolean present(ServerLevel level,Installation a) {
        var pos=a.site.pos();
        if (!Site.of(level,pos).equals(a.site)) return false;
        var marker=marker(level,pos);
        return marker!=null && a.id.equals(marker.id()) && level.getBlockState(pos)==a.block();
    }

    static boolean reconcile(ServerLevel level,Installation a) {
        var pos=a.site.pos();
        if (changing || !loaded(level,pos)) return true;
        changing=true;
        try {
            project(level,a);
            // A committed placement can be replayed into air. An old scan without a
            // physical antenna is not proof that the old installation ever succeeded.
            if (present(level,a) || !a.legacy && level.isEmptyBlock(pos)) return true;
            // The chunk may predate a completed pickup followed by a new placement.
            // Wait for that orphan's own cleanup instead of cancelling the new scan.
            var old=marker(level,pos);
            return old!=null && (old.id()!=null && !store.current().live().containsKey(old.id())
                    || old.legacy() && store.current().legacyReturns().contains(a.site)
                    && level.getBlockState(pos)==Utopia.PLACED_ANTENNA.get().defaultBlockState());
        } finally { changing=false; }
    }

    static boolean pickup(ServerPlayer p,BlockPos pos) {
        var level=p.serverLevel();
        var site=Site.of(level,pos);
        var a=at(store.current(),site);
        var marker=marker(level,pos);
        if (marker==null || changing) return false;
        if (a==null) {
            if (!marker.legacy() || store.current().legacyReturns().contains(site)) return false;
        } else if (a.phase!=Phase.IDLE || a.expires<=level.getGameTime() || !present(level,a)) return false;
        var plan=new InventoryPlan(p.getInventory());
        if (!plan.add(new ItemStack(Utopia.RECEIVER.get()))) {
            p.displayClientMessage(net.minecraft.network.chat.Component.literal("Освободите место для антенны"),true);
            return false;
        }
        return Contracts.saveField(p,PlayerWallet.journal(p).copy(),plan,"Антенна возвращена",new Change(null,site));
    }

    /** Include cancellation, expiry and admin removal in the same decision as the journal change. */
    static Result commit(ServerPlayer p,CompoundTag journal,Change change,Supplier<Result> save) {
        if (changing) return Result.BUSY;
        var before=PlayerWallet.journal(p);
        AntennaStore.Snapshot next=null;
        for (String key:FieldWork.SCANS) {
            if (!before.contains(key) || journal.contains(key)) continue;
            var a=find(p,before.getCompound(key));
            if (a==null || a.phase!=Phase.SEARCHING) continue;
            if (next==null) next=store.current().copy();
            next.live().remove(a.id);
        }
        Installation placing=null;
        if (change!=null) {
            if (next==null) next=store.current().copy();
            var put=change.put;
            if (put!=null) {
                if (!PlayerOwners.matches(put.owner,p) || at(next,put.site)!=null) return Result.CONFLICT;
                if (put.phase==Phase.LOCKED) {
                    var old=store.current().live().get(put.id);
                    if (old==null || !old.current(before,System.currentTimeMillis()) || !present(p.serverLevel(),old))
                        return Result.CONFLICT;
                } else placing=put;
                next.live().put(put.id,put);
            } else {
                var old=at(next,change.pickup);
                if (old!=null) next.live().remove(old.id);
                else if (!next.legacyReturns().add(change.pickup)) return Result.CONFLICT;
            }
        }
        if (next==null) return save.get();
        return transact(p,journal,next,placing,save);
    }

    static Result transact(ServerPlayer p,CompoundTag journal,AntennaStore.Snapshot next,
                            Installation placing,Supplier<Result> save) {
        if (changing) return Result.BUSY;
        changing=true;
        var previous=store.current();
        boolean committed=false,uncertain=false;
        BlockState original=null;
        try {
            try {
                if(!PlayerWallet.jsonActive())store.prepare(p.getUUID(),journal,next);
            } catch (IOException|RuntimeException ex) {
                PlayerWallet.reportFailure("Cannot prepare antenna operation",ex);
                return Result.ANTENNA_WRITE_FAILED;
            }
            if (placing!=null) {
                var level=p.serverLevel();
                var pos=placing.site.pos();
                if (!loaded(level,pos) || !level.isEmptyBlock(pos)) return Result.CONFLICT;
                original=level.getBlockState(pos);
                // Stage without client or neighbor updates. Bind before publishing the debit.
                if (!level.setBlock(pos,placing.block(),Block.UPDATE_KNOWN_SHAPE) || !bind(level,placing)) return Result.CONFLICT;
            }
            var result=PlayerWallet.jsonActive()?NamedPlayerTransactions.withAntenna(p,store,next,save):save.get();
            if (!result.ok()) return result;
            if(!PlayerWallet.jsonActive())store.committed(next);
            committed=true;
            return Result.COMMITTED;
        } catch(RuntimeException|Error ex){
            // Do not undo a physical stage when the durable decision may be next.
            uncertain=PlayerWallet.jsonActive();throw ex;
        } finally {
            try {
                if (original!=null&&!uncertain) {
                    var level=p.serverLevel();
                    var pos=placing.site.pos();
                    if (committed) {
                        level.sendBlockUpdated(pos,original,placing.block(),Block.UPDATE_ALL);
                        level.updateNeighborsAt(pos,placing.block().getBlock());
                    } else {
                        var marker=marker(level,pos);
                        if (level.getBlockState(pos)==placing.block()
                                && (marker==null || marker.legacy() || placing.id.equals(marker.id()))
                                && !level.setBlock(pos,original,Block.UPDATE_KNOWN_SHAPE))
                            Utopia.LOGGER.error("Could not undo uncommitted antenna {}",placing.id);
                    }
                }
                if (committed) {
                    for (var old:previous.live().values()) {
                        var replacement=next.live().get(old.id);
                        if (replacement==null) remove(p.serverLevel(),old);
                        else if (!replacement.equals(old)) project(p.serverLevel(),replacement);
                    }
                    for (var site:next.legacyReturns()) if (!previous.legacyReturns().contains(site))
                        removeLegacy(p.serverLevel(),site);
                }
            } finally { changing=false; }
        }
    }

    private static boolean bind(ServerLevel level,Installation a) {
        var pos=a.site.pos();
        var marker=marker(level,pos);
        if (marker==null || level.getBlockState(pos)!=a.block()
                || !marker.legacy() && !a.id.equals(marker.id())) return false;
        marker.bind(a.id,a.expires);
        return true;
    }

    private static void remove(ServerLevel level,Installation a) {
        var pos=a.site.pos();
        if (!Site.of(level,pos).equals(a.site)) return;
        var marker=marker(level,pos);
        if (marker!=null && a.id.equals(marker.id())) level.removeBlock(pos,false);
    }

    private static void removeLegacy(ServerLevel level,Site site) {
        var pos=site.pos();
        if (!Site.of(level,pos).equals(site)) return;
        var marker=marker(level,pos);
        var state=Utopia.PLACED_ANTENNA.get().defaultBlockState();
        if (marker!=null && marker.legacy() && level.getBlockState(pos)==state) level.removeBlock(pos,false);
    }

    private static void project(ServerLevel level,Installation a) {
        var pos=a.site.pos();
        if (!Site.of(level,pos).equals(a.site) || !loaded(level,pos)) return;
        if (level.isEmptyBlock(pos)) {
            if (!a.legacy && level.setBlock(pos,a.block(),Block.UPDATE_ALL)) bind(level,a);
            return;
        }
        var marker=marker(level,pos);
        if (marker==null) return;
        boolean old=a.legacy && marker.legacy() && level.getBlockState(pos).is(Utopia.ANTENNA.get());
        if (!old && !a.id.equals(marker.id())) return;
        if (level.getBlockState(pos)==a.block()) {
            if (old) bind(level,a);
        } else if (a.phase==Phase.LOCKED && level.getBlockState(pos).is(Utopia.ANTENNA.get())
                && level.setBlock(pos,a.block(),Block.UPDATE_ALL)) bind(level,a);
    }

    static void checkMarker(ServerLevel level,BlockPos pos,UUID id) {
        if (changing || store==null) return;
        if (id==null) {
            var site=Site.of(level,pos);
            if (store.current().legacyReturns().contains(site)) removeLegacy(level,site);
            return;
        }
        // A scheduled tick has no generation. Only the marker currently in the chunk can expire.
        var a=store.current().live().get(id);
        if (a==null) {
            var marker=marker(level,pos);
            if (marker!=null && id.equals(marker.id())) level.removeBlock(pos,false);
        } else if (a.site.equals(Site.of(level,pos)) && level.getGameTime()>=a.expires
                && System.currentTimeMillis()>=retryAt) {
            // Commit all expirations of this level together before removing any block.
            due.computeIfAbsent(a.site.dimension,unused->new HashSet<>()).add(id);
        }
    }

    static void removed(ServerLevel level,BlockPos pos,UUID id) {
        if (changing || store==null) return;
        var a=store.current().live().get(id);
        if (a==null || !a.site.equals(Site.of(level,pos))) return;
        var next=store.current().copy();
        next.live().remove(id);
        checkpoint(next);
    }

    private static boolean checkpoint(AntennaStore.Snapshot next) {
        try {
            store.checkpoint(next);
            return true;
        } catch (IOException|RuntimeException ex) {
            PlayerWallet.requireKnownOutcome(ex);
            retryAt=System.currentTimeMillis()+10000;
            PlayerWallet.reportFailure("Cannot retire antenna",ex);
            return false;
        }
    }

    @SubscribeEvent
    public static void tick(TickEvent.LevelTickEvent event) {
        if (event.phase!=TickEvent.Phase.END || !(event.level instanceof ServerLevel level)
                || store==null || changing || store.current().live().isEmpty() && due.isEmpty()) return;
        boolean sweep=level.getGameTime()%20==0;
        if (!sweep && due.isEmpty()) return;
        String dimension=level.dimension().location().toString();
        var ids=due.remove(dimension);
        if (!sweep && ids==null) return;
        long now=System.currentTimeMillis();
        if (now<retryAt) return;
        var expired=new ArrayList<Installation>();
        changing=true;
        try {
            if (sweep) {
                for (var a:store.current().live().values()) {
                    if (!a.site.dimension.equals(dimension)) continue;
                    if (a.expires<=level.getGameTime() || a.phase==Phase.SEARCHING
                            && (now>=a.until || a.air!=0 && FieldWork.event(now)!=a.air)) expired.add(a);
                    else project(level,a);
                }
            } else {
                for (var id:ids) {
                    var a=store.current().live().get(id);
                    if (a!=null && a.site.dimension.equals(dimension) && a.expires<=level.getGameTime()) expired.add(a);
                }
            }
            if (!expired.isEmpty()) {
                var next=store.current().copy();
                expired.forEach(a->next.live().remove(a.id));
                if (checkpoint(next)) expired.forEach(a->remove(level,a));
            }
        } finally { changing=false; }
    }

    static AntennaStore.Snapshot snapshot() { return store.current().copy(); }
    private Antennas() {}
}
