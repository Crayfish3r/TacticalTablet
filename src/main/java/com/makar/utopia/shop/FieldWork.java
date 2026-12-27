package com.makar.utopia.shop;

import com.makar.utopia.Performance;
import com.makar.utopia.Utopia;
import com.makar.utopia.boundary.CityBoundaries;
import com.makar.utopia.inventory.InventoryPlan;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraftforge.registries.RegistryObject;

import java.util.*;

import static com.makar.utopia.shop.ContractMechanics.hint;
import static com.makar.utopia.shop.ContractBook.*;
import static com.makar.utopia.shop.ContractNetwork.*;

final class FieldWork {
    static final String EVENT="signal_event", COLD="cold_chain", AD="broadcast";
    private static final String TOKEN=ContractItems.CARGO;
    static final long HOUR=3_600_000L, WINDOW=900_000L;
    private static final List<BlockPos> SITES=List.of(new BlockPos(100,70,168),new BlockPos(71,70,229),
            new BlockPos(-556,63,-92),new BlockPos(-37,69,-465),new BlockPos(-612,63,-71),new BlockPos(36,67,-456));
    private static final Point ROOF=new Point(-1,-275,12), CLINIC=new Point(-147,132,11);
    private static final String SCAN="radioScan", BROADCAST_SCAN="broadcastScan", PERSONAL_SCAN="personalScan";
    static final List<String> SCANS=List.of(SCAN,BROADCAST_SCAN,PERSONAL_SCAN);
    private static final long SEARCH_MS=18_000;
    private static BlockPos point(FieldRules.Site site) { return new BlockPos(site.x(),site.y(),site.z()); }
    private static final Map<UUID,Long> notices=new HashMap<>();
    private static final Map<UUID,Long> retryBroadcast=new HashMap<>(),retryPersonal=new HashMap<>();
    private FieldWork() {}

    static void leave(ServerPlayer p) {
        notices.remove(p.getUUID());
        retryBroadcast.remove(p.getUUID());
        retryPersonal.remove(p.getUUID());
    }
    static void clear() { notices.clear(); retryBroadcast.clear(); retryPersonal.clear(); }
    static void join(ServerPlayer p) { notices.put(p.getUUID(),0L); }
    static void sound(ServerPlayer p,RegistryObject<SoundEvent> s) {
        p.playNotifySound(s.get(),SoundSource.PLAYERS,0.65f,1);
    }
    static long event(long now) {
        long id=now/HOUR;
        return now%HOUR<WINDOW && !Market.eventClaimed(id)?id:0;
    }
    static long nextHour(long now) { return (now/HOUR+1)*HOUR; }
    static boolean lost(String id,CompoundTag run,long now) {
        return EVENT.equals(id) && run.getInt("step")<2 && (event(now)==0 || event(now)!=run.getLong("event"));
    }
    static int contractCount(CompoundTag active) {
        return active.size()-(active.contains(EVENT)?1:0);
    }

    static String scanKey(CompoundTag journal,boolean shared) {
        if (journal.contains(SCAN) && shared==EVENT.equals(journal.getCompound(SCAN).getString("job"))) return SCAN;
        return shared?BROADCAST_SCAN:PERSONAL_SCAN;
    }

    /** Old scans have no installation identity. Keep their original NBT and only adopt
     * a searching block after checking the route, time window and current attempt. */
    static boolean migrate(ServerPlayer p,long now) {
        var original=PlayerWallet.journal(p);
        var active=original.getCompound("active");
        boolean runs=FIELD.stream().anyMatch(id->active.contains(id) && !active.getCompound(id).hasUUID(Antennas.ATTEMPT));
        boolean scans=SCANS.stream().anyMatch(key->original.contains(key) && !original.getCompound(key).hasUUID(Antennas.ID));
        if (!runs && !scans) return true;
        var journal=original.copy();
        var backup=new CompoundTag();
        var entries=Antennas.snapshot();
        var level=p.serverLevel();
        for (var candidate:p.server.getAllLevels()) if (CityBoundaries.isLesetsk(candidate)) level=candidate;
        for (String id:FIELD) {
            if (!active.contains(id) || active.getCompound(id).hasUUID(Antennas.ATTEMPT)) continue;
            backup.put(id,active.getCompound(id).copy());
            journal.getCompound("active").getCompound(id).putUUID(Antennas.ATTEMPT,UUID.randomUUID());
        }
        for (String key:SCANS) {
            if (!original.contains(key)) continue;
            var old=original.getCompound(key);
            if (old.hasUUID(Antennas.ID)) continue;
            backup.put(key,original.get(key).copy());
            journal.remove(key);
            var id=old.getString("job");
            boolean shared=EVENT.equals(id);
            if (!FIELD.contains(id) || !key.equals(scanKey(original,shared)) || old.contains(Antennas.ID)
                    || old.contains(Antennas.ATTEMPT) || !old.contains("at",net.minecraft.nbt.Tag.TAG_LONG)
                    || !old.contains("ready",net.minecraft.nbt.Tag.TAG_LONG)) continue;
            var pos=BlockPos.of(old.getLong("at"));
            var site=Antennas.Site.of(level,pos);
            if (entries.live().values().stream().anyMatch(a->a.site().equals(site))) continue;
            long start=old.getLong("ready")-SEARCH_MS;
            long air=old.getLong("air");
            var run=journal.getCompound("active").getCompound(id);
            if (start<=0 || start>now || level.isOutsideBuildHeight(pos)) continue;
            if (shared) {
                if (air==0 || air!=event(now) || air!=event(start) || run.getLong("event")==air
                        || !FieldRules.listens(air,pos.getX(),pos.getY(),pos.getZ())) continue;
            } else {
                var job=Contracts.book.find(id);
                if (air!=0 || !active.contains(id) || active.getCompound(id).contains(Antennas.ATTEMPT)
                        || run.getInt("step")!=0 || Contracts.expired(job,run,now)
                        || start<run.getLong("until")-job.duration()*MINUTE) continue;
                if (run.contains("roofIndex")) {
                    int roof=run.getInt("roofIndex");
                    if (roof<0 || roof>=FieldRules.STARTS.size()
                            || !FieldRules.STARTS.get(roof).covers(pos.getX(),pos.getY(),pos.getZ())) continue;
                } else if (COLD.equals(id) || pos.getY()<75
                        || !"TISHINA".equals(CityBoundaries.contractArea(level,pos.getX(),pos.getZ()))) continue;
            }
            var a=new Antennas.Installation(UUID.randomUUID(),p.getUUID(),site,id,
                    shared?UUID.randomUUID():run.getUUID(Antennas.ATTEMPT),Antennas.Phase.SEARCHING,
                    old.getLong("ready"),level.getGameTime()+Antennas.SEARCH_TICKS,
                    shared?air*HOUR+WINDOW:run.getLong("until"),air,true);
            entries.live().put(a.id(),a);
            journal.put(key,a.scan());
        }
        if (!journal.contains("fieldBefore052")) journal.put("fieldBefore052",backup);
        return Antennas.transact(p,journal,entries,null,
                ()->TransactionService.commit(p,Map.of(),PlayerWallet.balance(p),journal,null)).ok();
    }

    static void broadcast(List<Card> cards,CompoundTag journal,long now) {
        long air=event(now);
        if (air==0 || journal.getCompound("active").getCompound(EVENT).getLong("event")==air) return;
        var scan=journal.getCompound(scanKey(journal,true));
        boolean pending=scan.getLong("air")==air;
        if (!pending && !Contracts.broadcastEligible(journal)) return;
        var point=pending?BlockPos.of(scan.getLong("at")):point(FieldRules.roof(air));
        String task=pending?(now>=scan.getLong("ready")?"Проверьте результат сигнала":"Приём сигнала"):
                "Антенна • радиус 4 м";
        cards.add(new Card(AD,2,"Эфир • один груз","Установи антенну у общей метки в «Тишине». Кто первым заберёт груз, сможет сдать его Спектру или вскрыть.",0,
                Status.ACTIVE,0,List.of(task+" • "+point.toShortString()),"Вскрыть или продать за $65",
                air*HOUR+WINDOW,AD.equals(journal.getString("track")),point.getX(),point.getZ(),4));
    }
    static boolean canTrack(CompoundTag journal,String id,long now) {
        long air=event(now);
        return AD.equals(id) && air>0 && journal.getCompound("active").getCompound(EVENT).getLong("event")!=air
                && (Contracts.broadcastEligible(journal) || journal.getCompound(scanKey(journal,true)).getLong("air")==air);
    }

    static Integer markerHeight(ServerPlayer p,int x,int z) {
        var journal=PlayerWallet.journal(p);
        var active=journal.getCompound("active");
        var shared=active.getCompound(EVENT);
        if (shared.getInt("step")==1) {
            var pos=target(shared);
            if (pos.getX()==x && pos.getZ()==z) return pos.getY();
        }
        var id=current(active);
        var run=active.getCompound(id);
        if (!id.isEmpty() && run.getInt("step")==1) {
            var pos=target(run);
            if (pos.getX()==x && pos.getZ()==z) return pos.getY();
        }
        if (run.contains("roofIndex") && run.getInt("step")==0) {
            var roof=FieldRules.STARTS.get(run.getInt("roofIndex"));
            if (roof.x()==x && roof.z()==z) return roof.y();
        }
        long air=event(System.currentTimeMillis());
        var scan=journal.getCompound(scanKey(journal,true));
        if (air!=0 && scan.getLong("air")==air) {
            var pos=BlockPos.of(scan.getLong("at"));
            if (pos.getX()==x && pos.getZ()==z) return pos.getY();
        }
        if (air!=0 && FieldRules.roof(air).x()==x && FieldRules.roof(air).z()==z) return FieldRules.roof(air).y();
        return null;
    }

    private static BlockPos target(CompoundTag run) {
        if (run.contains("cacheIndex")) return point(FieldRules.CACHES.get(run.getInt("cacheIndex")));
        if (run.contains("airCargo")) return point(FieldRules.CARGO.get(Math.floorMod(run.getInt("airCargo"),FieldRules.CARGO.size())));
        return SITES.get(Math.floorMod(run.getInt("site"),SITES.size()));
    }

    static Point pin(Job job,CompoundTag run,List<String> lines) {
        if (run.getInt("step")==0) {
            if (run.contains("roofIndex")) {
                var roof=FieldRules.STARTS.get(run.getInt("roofIndex"));
                lines.set(0,"Антенна • "+point(roof).toShortString()+" • радиус 4 м");
                return new Point(roof.x(),roof.z(),4);
            }
            if (job.id().equals(COLD)) lines.set(0,"Лагерь • Shift + ПКМ пустой рукой по блоку у метки");
            else lines.set(0,"Антенна на крыше «Тишины» • 18 с");
            return job.id().equals(COLD)?CLINIC:ROOF;
        }
        var pos=target(run);
        lines.set(1,"ПКМ по грузу • "+pos.toShortString());
        return new Point(pos.getX(),pos.getZ(),4);
    }

    static boolean busy(CompoundTag active) {
        return !current(active).isEmpty();
    }
    private static String current(CompoundTag active) {
        for (String id:FIELD) if (!EVENT.equals(id) && active.contains(id)) return id;
        return "";
    }

    static boolean use(ServerPlayer p,BlockPos pos,Direction face,BlockState state) {
        var journal=PlayerWallet.journal(p);
        var active=journal.getCompound("active");
        var id=current(active);
        var run=active.getCompound(id);
        var hand=p.getMainHandItem();
        var level=p.serverLevel();
        if (p.isShiftKeyDown() && state.is(Utopia.PLACED_ANTENNA.get()) && !state.getValue(FieldBlock.LOCKED)) {
            Antennas.pickup(p,pos);
            return true;
        }
        if (hand.is(Utopia.PACKAGE.get()) && p.isShiftKeyDown()) return open(p);
        long now=System.currentTimeMillis();
        if (hand.is(Utopia.RECEIVER.get()) && !state.is(Utopia.CARGO.get())) {
            var base=state;
            var at=pos.above();
            if (face!=Direction.UP || !base.isFaceSturdy(level,pos,Direction.UP) || level.isOutsideBuildHeight(at)
                    || !level.isEmptyBlock(at) || !level.isUnobstructed(Utopia.ANTENNA.get().defaultBlockState(),at,
                    net.minecraft.world.phys.shapes.CollisionContext.empty())) {
                hint(p,"Нужна свободная площадка на твёрдом блоке");
                return true;
            }
            long air=event(now);
            boolean shared=FieldRules.listens(air,at.getX(),at.getY(),at.getZ());
            boolean personal=!id.isEmpty() && run.getInt("step")==0
                    && !Contracts.expired(Contracts.book.find(id),run,now)
                    && (run.contains("roofIndex")
                    ?FieldRules.STARTS.get(run.getInt("roofIndex")).covers(at.getX(),at.getY(),at.getZ())
                    :!id.equals(COLD) && pos.getY()>=74 && level.canSeeSky(at)
                    && "TISHINA".equals(CityBoundaries.contractArea(level,pos.getX(),pos.getZ())));
            if (shared && !Contracts.broadcastEligible(journal)) {
                // Preserve an already accepted personal order on a roof also used by the broadcast.
                if (!personal) { NewPlayerExperience.hint(p,"Эфир доступен после 5 контрактов и 50 репутации Спектра"); return true; }
                shared=false;
            }
            String key=scanKey(journal,shared);
            if ((shared || personal) && journal.contains(key)) {
                hint(p,"Проверьте антенну, которая уже принимает сигнал");
                return true;
            }
            if (shared && active.getCompound(EVENT).getLong("event")==air) {
                hint(p,"Метка груза эфира уже получена");
                return true;
            }
            boolean working=shared || personal;
            if (!PlayerWallet.initialize(p)) return true;
            var next=journal.copy();
            var plan=new InventoryPlan(p.getInventory());
            plan.set(p.getInventory().selected,hand.copyWithCount(hand.getCount()-1));
            if (working && !shared && !run.hasUUID(Antennas.ATTEMPT)) return true;
            var installation=new Antennas.Installation(UUID.randomUUID(),p.getUUID(),Antennas.Site.of(level,at),
                    shared?EVENT:working?id:"",working && !shared?run.getUUID(Antennas.ATTEMPT):UUID.randomUUID(),
                    working?Antennas.Phase.SEARCHING:Antennas.Phase.IDLE,working?now+SEARCH_MS:0,
                    level.getGameTime()+(working?Antennas.SEARCH_TICKS:Antennas.PROP_TICKS),
                    shared?air*HOUR+WINDOW:working?run.getLong("until"):0,shared?air:0,false);
            if (working) {
                next.put(key,installation.scan());
                if (shared) next.putString("track",AD);
            }
            if (Contracts.saveField(p,next,plan,working?"Приём • вернитесь к антенне через 18 с":
                    "Нет сигнала • Shift + ПКМ — забрать антенну",new Antennas.Change(installation,null))
                    && working) sound(p,Utopia.SCAN);
            return true;
        }
        if (id.equals(COLD) && !run.contains("roofIndex") && run.getInt("step")==0 && CLINIC.contains(pos.getX(),pos.getZ())
                && !Contracts.expired(Contracts.book.find(id),run,now) && hand.isEmpty() && p.isShiftKeyDown()) {
            lock(p,id,null,null);
            return true;
        }
        if (state.is(Utopia.CARGO.get())) {
            if (canTake(EVENT,active.getCompound(EVENT),pos,now)) take(p,EVENT,pos);
            else if (!id.isEmpty() && canTake(id,run,pos,now)) take(p,id,pos);
            else hint(p,"Нет сигнала этого груза");
            return true;
        }
        return false;
    }

    private static boolean canTake(String id,CompoundTag run,BlockPos pos,long now) {
        return run.getInt("step")==1 && !Contracts.expired(Contracts.book.find(id),run,now) && target(run).equals(pos);
    }

    static void tick(ServerPlayer p,long now) {
        long started=Performance.Time.FIELD_WORK.start();
        try {
            var journal=PlayerWallet.journal(p);
            long air=event(now);
            if (!Contracts.broadcastEligible(journal) && journal.getCompound(scanKey(journal,true)).getLong("air")!=air) air=0;
            var old=notices.put(p.getUUID(),air);
            if ((old==null && air!=0) || old!=null && old!=air) {
                if (air!=0) sound(p,Utopia.EVENT);
                Contracts.sync(p,air!=0?"Открытый эфир • «Тишина» • сигнал доступен всем":old==null?"":"Эфир закрыт");
            }
            if (journal.contains(SCAN) || journal.contains(BROADCAST_SCAN) || journal.contains(PERSONAL_SCAN)) {
                updateScan(p,now,true);
                updateScan(p,now,false);
                journal=PlayerWallet.journal(p);
            }
            var active=journal.getCompound("active");
            if (active.isEmpty()) return;
            if (active.contains(EVENT)) updateCargo(p,EVENT,active.getCompound(EVENT),now);
            var id=current(active);
            if (!id.isEmpty()) updateCargo(p,id,active.getCompound(id),now);
        } finally { Performance.Time.FIELD_WORK.end(started); }
    }

    private static void updateScan(ServerPlayer p,long now,boolean shared) {
        var journal=PlayerWallet.journal(p);
        String key=scanKey(journal,shared);
        if (!journal.contains(key)) return;
        var retries=shared?retryBroadcast:retryPersonal;
        if (now<retries.getOrDefault(p.getUUID(),0L)) return;
        var scan=journal.getCompound(key);
        var a=Antennas.find(p,scan);
        var level=p.serverLevel();
        var active=journal.getCompound("active");
        String job=scan.getString("job");
        if (!shared && active.contains(job)
                && Contracts.expired(Contracts.book.find(job),active.getCompound(job),now)) return;
        boolean valid=a!=null && a.current(journal,now) && a.expires()>level.getGameTime()
                && a.site().dimension().equals(level.dimension().location().toString());
        if (!valid || !Antennas.reconcile(level,a)) {
            var next=journal.copy();
            next.remove(key);
            if (!Contracts.save(p,next,new InventoryPlan(p.getInventory()),PlayerWallet.balance(p),"Сигнал недоступен"))
                retries.put(p.getUUID(),now+10000);
            return;
        }
        var pos=a.site().pos();
        long left=a.ready()-now;
        if (left>0) hint(p,"Поиск сигнала • "+((left+999)/1000)+" с");
        else if (!Antennas.present(level,a) || !pos.closerToCenterThan(p.position(),7)
                || p.containerMenu!=p.inventoryMenu) {
            if (p.tickCount%60==0 || left>-600) {
                hint(p,"Проверьте результат сигнала • "+pos.toShortString());
                Contracts.refresh(p);
            }
        } else if ((!shared || !active.contains(EVENT)) && !lock(p,job,a,key))
            retries.put(p.getUUID(),now+10000);
    }

    private static void updateCargo(ServerPlayer p,String id,CompoundTag run,long now) {
        if (run.getInt("step")!=1 || Contracts.expired(Contracts.book.find(id),run,now)) return;
        var level=p.serverLevel();
        var pos=target(run);
        if (!pos.closerToCenterThan(p.position(),28) || !Antennas.loaded(level,pos)) return;
        if (level.isEmptyBlock(pos) && level.getBlockState(pos.below()).isFaceSturdy(level,pos.below(),Direction.UP)
                && level.isUnobstructed(Utopia.CARGO.get().defaultBlockState(),pos,net.minecraft.world.phys.shapes.CollisionContext.empty())) {
            if (level.setBlock(pos,Utopia.CARGO.get().defaultBlockState(),Block.UPDATE_ALL)) level.scheduleTick(pos,Utopia.CARGO.get(),600);
        }
        if (p.tickCount%60==0) {
            sound(p,Utopia.BEEP);
            hint(p,"Сигнал • "+Math.round(Math.sqrt(pos.distToCenterSqr(p.position())))+" м");
        }
    }

    private static boolean lock(ServerPlayer p,String id,Antennas.Installation antenna,String scanKey) {
        var j=TransactionService.journal(p);
        var plan=new InventoryPlan(p.getInventory());
        var active=j.getCompound("active");
        long now=System.currentTimeMillis();
        long air=antenna==null?0:antenna.air();
        if (antenna!=null && (!antenna.current(j,now) || antenna.ready()>now
                || !Antennas.present(p.serverLevel(),antenna))) return false;
        if (id.equals(EVENT)) {
            // A persisted and revalidated scan started before the update may finish; no new scan can start.
            if (!Contracts.broadcastEligible(j) && (scanKey==null || !j.contains(scanKey)
                    || j.getCompound(scanKey).getLong("air")!=air)) return false;
            if (air==0 || air!=event(now) || active.contains(EVENT)) return false;
            var fresh=new CompoundTag();
            fresh.putLong("event",air);
            fresh.putUUID(Antennas.ATTEMPT,antenna.attempt());
            fresh.putLong("until",now+Contracts.book.find(EVENT).duration()*MINUTE);
            j.remove("kept_"+EVENT);
            active.put(id,fresh);
            j.put("active",active);
        }
        var run=active.getCompound(id);
        if (!run.contains("cacheIndex") && !id.equals(EVENT)) {
            // Preserve the original pool only for pre-update jobs already underway.
            run.putInt("site",id.equals("signal_market")?2+p.getRandom().nextInt(4):p.getRandom().nextInt(2));
        }
        if (scanKey!=null) j.remove(scanKey);
        if (id.equals(EVENT)) run.putInt("airCargo",FieldRules.cargo(air));
        run.putInt("step",1);
        j.putString("track",id);
        var change=antenna==null?null:new Antennas.Change(antenna.locked(p.serverLevel().getGameTime()),null);
        if (!Contracts.saveField(p,j,plan,"Метка груза • "+target(run).toShortString(),change)) return false;
        sound(p,id.equals(COLD)?Utopia.BEEP:Utopia.LOCKED);
        return true;
    }

    private static void take(ServerPlayer p,String id,BlockPos pos) {
        var j=TransactionService.journal(p);
        var run=j.getCompound("active").getCompound(id);
        var plan=new InventoryPlan(p.getInventory());
        if (!canTake(id,run,pos,System.currentTimeMillis()) || !p.serverLevel().getBlockState(pos).is(Utopia.CARGO.get())) return;
        if (id.equals(EVENT) && run.getLong("event")<=j.getLong("radioWin")) return;
        var physical=p.serverLevel().getBlockEntity(pos);
        var cargo=new ItemStack(Utopia.PACKAGE.get());
        cargo.getOrCreateTag().putString("Shipment",id);
        if (!ContractItems.issue(plan,run,cargo)) { hint(p,"Освободи слот для груза"); return; }
        run.putInt("source",1);
        run.putInt("step",2);
        if (id.equals(EVENT)) j.putLong("radioWin",run.getLong("event"));
        if (Contracts.save(p,j,plan,PlayerWallet.balance(p),id.equals(COLD)?"Термоконтейнер • доставь Доку":
                "Сдай заказчику или вскрой сам • Shift + ПКМ с грузом")) {
            if (p.serverLevel().getBlockState(pos).is(Utopia.CARGO.get())
                    && p.serverLevel().getBlockEntity(pos)==physical) p.serverLevel().removeBlock(pos,false);
            sound(p,Utopia.BEEP);
        }
    }

    static boolean open(ServerPlayer p) {
        if (p.containerMenu!=p.inventoryMenu || !p.inventoryMenu.getCarried().isEmpty()) return false;
        var tag=p.getMainHandItem().getTag();
        if (tag==null || !tag.hasUUID(TOKEN)) return false;
        String id=tag.getString("Shipment");
        if (!FIELD.contains(id) || id.equals(COLD)) return false;
        var j=TransactionService.journal(p);
        var run=j.getCompound("active").getCompound(id);
        if (run.getInt("step")!=2 || !ContractItems.matches(p.getMainHandItem(),run)
                || Contracts.expired(Contracts.book.find(id),run,System.currentTimeMillis())) {
            hint(p,"Пломба недействительна");
            return true;
        }
        var plan=new InventoryPlan(p.getInventory());
        plan.set(p.getInventory().selected,ItemStack.EMPTY);
        for (var item:FieldLoot.roll(net.minecraft.util.RandomSource.create(run.getUUID(TOKEN).getLeastSignificantBits()),false)) {
            if (!plan.add(item)) { hint(p,"Освободи три слота"); return true; }
        }
        if (TransactionService.finish(p,j,plan,PlayerWallet.balance(p),id,ContractOutcome.ALTERNATIVE,
                System.currentTimeMillis(),"Пломба сорвана • содержимое твоё, выплаты не будет").ok()) sound(p,Utopia.ALT);
        return true;
    }
}
