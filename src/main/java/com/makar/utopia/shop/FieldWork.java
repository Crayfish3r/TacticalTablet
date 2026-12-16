package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.boundary.CityBoundaries;
import com.makar.utopia.inventory.InventoryPlan;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraftforge.registries.RegistryObject;

import java.util.*;

import static com.makar.utopia.shop.ContractBook.*;
import static com.makar.utopia.shop.ContractNetwork.*;

final class FieldWork {
    static final String EVENT="signal_event", COLD="cold_chain", AD="broadcast";
    private static final String TOKEN="UtopiaCargo";
    static final long HOUR=3_600_000L, WINDOW=900_000L;
    private static final List<BlockPos> SITES=List.of(new BlockPos(100,70,168),new BlockPos(71,70,229),
            new BlockPos(-556,63,-92),new BlockPos(-37,69,-465),new BlockPos(-612,63,-71),new BlockPos(36,67,-456));
    private static final Point ROOF=new Point(-1,-275,12), CLINIC=new Point(-147,132,11);
    private static final String SCAN="radioScan", BROADCAST_SCAN="broadcastScan", PERSONAL_SCAN="personalScan";
    private static BlockPos point(FieldRules.Site site) { return new BlockPos(site.x(),site.y(),site.z()); }
    private static final Map<UUID,Long> notices=new HashMap<>();
    private FieldWork() {}

    static void leave(ServerPlayer p) {
        notices.remove(p.getUUID());
    }
    static void clear() { notices.clear(); }
    static void join(ServerPlayer p) { notices.put(p.getUUID(),0L); }
    static void sound(ServerPlayer p,RegistryObject<SoundEvent> s) {
        p.playNotifySound(s.get(),SoundSource.PLAYERS,0.65f,1);
    }
    private static void hint(ServerPlayer p,String text) {
        p.displayClientMessage(Component.literal(text),true);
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

    static void broadcast(List<Card> cards,CompoundTag journal,long now) {
        long air=event(now);
        if (air==0 || journal.getCompound("active").getCompound(EVENT).getLong("event")==air) return;
        var scan=journal.getCompound(scanKey(journal,true));
        boolean pending=scan.getLong("air")==air;
        var point=pending?BlockPos.of(scan.getLong("at")):point(FieldRules.roof(air));
        String task=pending?(now>=scan.getLong("ready")?"Проверьте результат сигнала":"Приём сигнала"):
                "Антенна • радиус 4 м";
        cards.add(new Card(AD,2,"Эфир • один груз","Установи антенну у общей метки в «Тишине». Кто первым заберёт груз, сможет сдать его Спектру или вскрыть.",0,
                Status.ACTIVE,0,List.of(task+" • "+point.toShortString()),"Вскрыть или продать за $65",
                air*HOUR+WINDOW,AD.equals(journal.getString("track")),point.getX(),point.getZ(),4));
    }
    static boolean canTrack(CompoundTag journal,String id,long now) {
        long air=event(now);
        return AD.equals(id) && air>0 && journal.getCompound("active").getCompound(EVENT).getLong("event")!=air;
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

    static boolean use(ServerPlayer p,BlockPos pos,Direction face) {
        if (!pos.closerToCenterThan(p.position(),6)) return false;
        var journal=PlayerWallet.journal(p);
        var active=journal.getCompound("active");
        var id=current(active);
        var run=active.getCompound(id);
        var hand=p.getMainHandItem();
        var level=p.serverLevel();
        var state=level.getBlockState(pos);
        if (p.isShiftKeyDown() && state.is(Utopia.PLACED_ANTENNA.get()) && !state.getValue(FieldBlock.LOCKED)) {
            var plan=new InventoryPlan(p.getInventory());
            if (!plan.add(new ItemStack(Utopia.RECEIVER.get()))) {
                hint(p,"Освободите место для антенны");
                return true;
            }
            if (level.removeBlock(pos,false)
                    && !Contracts.save(p,journal.copy(),plan,PlayerWallet.balance(p),"Антенна возвращена")
                    && level.setBlock(pos,state,Block.UPDATE_ALL)) {
                level.scheduleTick(pos,Utopia.PLACED_ANTENNA.get(),3000);
            }
            return true;
        }
        if (hand.is(Utopia.PACKAGE.get()) && p.isShiftKeyDown()) return open(p);
        long now=System.currentTimeMillis();
        if (hand.is(Utopia.RECEIVER.get()) && !level.getBlockState(pos).is(Utopia.CARGO.get())) {
            var base=level.getBlockState(pos);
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
            var block=working?Utopia.ANTENNA.get():Utopia.PLACED_ANTENNA.get();
            if (!PlayerWallet.initialize(p) || !level.setBlock(at,block.defaultBlockState(),Block.UPDATE_ALL)) return true;
            var next=journal.copy();
            var plan=new InventoryPlan(p.getInventory());
            plan.set(p.getInventory().selected,hand.copyWithCount(hand.getCount()-1));
            if (working) {
                var scan=new CompoundTag();
                scan.putLong("at",at.asLong());
                scan.putLong("ready",now+18000);
                scan.putString("job",shared?EVENT:id);
                scan.putLong("air",shared?air:0);
                next.put(key,scan);
                if (shared) next.putString("track",AD);
            }
            if (!Contracts.save(p,next,plan,PlayerWallet.balance(p),working?"Приём • вернитесь к антенне через 18 с":"Нет сигнала • Shift + ПКМ — забрать антенну")) {
                level.removeBlock(at,false);
                return true;
            }
            level.scheduleTick(at,block,working?36000:3000);
            if (working) sound(p,Utopia.SCAN);
            return true;
        }
        if (id.equals(COLD) && !run.contains("roofIndex") && run.getInt("step")==0 && CLINIC.contains(pos.getX(),pos.getZ())
                && !Contracts.expired(Contracts.book.find(id),run,now) && hand.isEmpty() && p.isShiftKeyDown()) {
            lock(p,id,0,null);
            return true;
        }
        if (level.getBlockState(pos).is(Utopia.CARGO.get())) {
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
        long air=event(now);
        var old=notices.put(p.getUUID(),air);
        if ((old==null && air!=0) || old!=null && old!=air) {
            if (air!=0) sound(p,Utopia.EVENT);
            Contracts.sync(p,air!=0?"Открытый эфир • «Тишина» • сигнал доступен всем":old==null?"":"Эфир закрыт");
        }
        updateScan(p,now,air,true);
        updateScan(p,now,air,false);
        var active=PlayerWallet.journal(p).getCompound("active");
        updateCargo(p,EVENT,active.getCompound(EVENT),now);
        var id=current(active);
        if (!id.isEmpty()) updateCargo(p,id,active.getCompound(id),now);
    }

    private static void updateScan(ServerPlayer p,long now,long air,boolean shared) {
        var journal=PlayerWallet.journal(p);
        String key=scanKey(journal,shared);
        if (journal.contains(key)) {
            var scan=journal.getCompound(key);
            if (shared!=EVENT.equals(scan.getString("job"))) return;
            var level=p.serverLevel();
            var active=journal.getCompound("active");
            var pos=BlockPos.of(scan.getLong("at"));
            String job=scan.getString("job");
            // Let expiry commit first. Otherwise a failed settlement also retries scan
            // cleanup against the same journal every ten ticks.
            if (!shared && active.contains(job)
                    && Contracts.expired(Contracts.book.find(job),active.getCompound(job),now)) return;
            boolean valid=shared?air!=0 && air==scan.getLong("air"):
                    active.contains(job) && active.getCompound(job).getInt("step")==0;
            boolean loaded=level.hasChunkAt(pos);
            if (!valid || loaded && !level.getBlockState(pos).is(Utopia.ANTENNA.get())) {
                var next=journal.copy();
                next.remove(key);
                if (Contracts.save(p,next,new InventoryPlan(p.getInventory()),PlayerWallet.balance(p),"Сигнал недоступен")
                        && loaded && level.getBlockState(pos).is(Utopia.ANTENNA.get())) level.removeBlock(pos,false);
                return;
            }
            long left=scan.getLong("ready")-now;
            if (left>0) hint(p,"Поиск сигнала • "+((left+999)/1000)+" с");
            else if (!loaded || !pos.closerToCenterThan(p.position(),7) || p.containerMenu!=p.inventoryMenu) {
                if (p.tickCount%60==0 || left>-600) {
                    hint(p,"Проверьте результат сигнала • "+pos.toShortString());
                    Contracts.sync(p,"");
                }
            } else if (lock(p,job,scan.getLong("air"),key)) {
                level.setBlock(pos,Utopia.PLACED_ANTENNA.get().defaultBlockState().setValue(FieldBlock.LOCKED,true),Block.UPDATE_ALL);
                level.scheduleTick(pos,Utopia.PLACED_ANTENNA.get(),3000);
            }
        }
    }

    private static void updateCargo(ServerPlayer p,String id,CompoundTag run,long now) {
        if (run.getInt("step")!=1 || Contracts.expired(Contracts.book.find(id),run,now)) return;
        var level=p.serverLevel();
        var pos=target(run);
        if (!pos.closerToCenterThan(p.position(),28) || !level.hasChunkAt(pos)) return;
        if (level.isEmptyBlock(pos) && level.getBlockState(pos.below()).isFaceSturdy(level,pos.below(),Direction.UP)
                && level.isUnobstructed(Utopia.CARGO.get().defaultBlockState(),pos,net.minecraft.world.phys.shapes.CollisionContext.empty())) {
            if (level.setBlock(pos,Utopia.CARGO.get().defaultBlockState(),Block.UPDATE_ALL)) level.scheduleTick(pos,Utopia.CARGO.get(),600);
        }
        if (p.tickCount%60==0) {
            sound(p,Utopia.BEEP);
            hint(p,"Сигнал • "+Math.round(Math.sqrt(pos.distToCenterSqr(p.position())))+" м");
        }
    }

    private static boolean lock(ServerPlayer p,String id,long air,String scanKey) {
        var j=PlayerWallet.journal(p).copy();
        var plan=new InventoryPlan(p.getInventory());
        var active=j.getCompound("active");
        if (id.equals(EVENT)) {
            long now=System.currentTimeMillis();
            if (air==0 || air!=event(now) || active.contains(EVENT)) return false;
            var fresh=new CompoundTag();
            fresh.putLong("event",air);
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
        if (!Contracts.save(p,j,plan,PlayerWallet.balance(p),"Метка груза • "+target(run).toShortString())) return false;
        sound(p,id.equals(COLD)?Utopia.BEEP:Utopia.LOCKED);
        return true;
    }

    private static void take(ServerPlayer p,String id,BlockPos pos) {
        var j=PlayerWallet.journal(p).copy();
        var run=j.getCompound("active").getCompound(id);
        var plan=new InventoryPlan(p.getInventory());
        var cargo=new ItemStack(Utopia.PACKAGE.get());
        UUID token=UUID.randomUUID();
        cargo.getOrCreateTag().putUUID(TOKEN,token);
        cargo.getOrCreateTag().putString("Shipment",id);
        if (!plan.add(cargo)) { hint(p,"Освободи слот для груза"); return; }
        run.putUUID(TOKEN,token);
        run.putInt("source",1);
        run.putInt("step",2);
        if (id.equals(EVENT)) j.putLong("radioWin",run.getLong("event"));
        if (Contracts.save(p,j,plan,PlayerWallet.balance(p),id.equals(COLD)?"Термоконтейнер • доставь Доку":
                "Сдай заказчику или вскрой сам • Shift + ПКМ с грузом")) {
            p.serverLevel().removeBlock(pos,false);
            sound(p,Utopia.BEEP);
        }
    }

    static boolean open(ServerPlayer p) {
        if (p.containerMenu!=p.inventoryMenu || !p.inventoryMenu.getCarried().isEmpty()) return false;
        var tag=p.getMainHandItem().getTag();
        if (tag==null || !tag.hasUUID(TOKEN)) return false;
        String id=tag.getString("Shipment");
        if (!FIELD.contains(id) || id.equals(COLD)) return false;
        var j=PlayerWallet.journal(p).copy();
        var run=j.getCompound("active").getCompound(id);
        if (run.getInt("step")!=2 || !run.hasUUID(TOKEN) || !run.getUUID(TOKEN).equals(tag.getUUID(TOKEN))
                || Contracts.expired(Contracts.book.find(id),run,System.currentTimeMillis())) {
            hint(p,"Пломба недействительна");
            return true;
        }
        var plan=new InventoryPlan(p.getInventory());
        plan.set(p.getInventory().selected,ItemStack.EMPTY);
        for (var item:FieldLoot.roll(net.minecraft.util.RandomSource.create(run.getUUID(TOKEN).getLeastSignificantBits()),false)) {
            if (!plan.add(item)) { hint(p,"Освободи три слота"); return true; }
        }
        j.getCompound("active").remove(id);
        if (id.equals(j.getString("track"))) j.remove("track");
        Contracts.recordCompletion(j,id,run,System.currentTimeMillis());
        j.putBoolean("kept_"+id,true);
        if (Contracts.save(p,j,plan,PlayerWallet.balance(p),"Пломба сорвана • содержимое твоё, выплаты не будет")) sound(p,Utopia.ALT);
        return true;
    }
}
