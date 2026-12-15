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
    private static final long HOUR=3600000L;
    private static final List<BlockPos> SITES=List.of(new BlockPos(100,70,168),new BlockPos(71,70,229),
            new BlockPos(-556,63,-92),new BlockPos(-37,69,-465),new BlockPos(-612,63,-71),new BlockPos(36,67,-456));
    private static final Point ROOF=new Point(-1,-275,12), CLINIC=new Point(-147,132,11);
    private record Scan(BlockPos pos,int started,String job,long event) {}
    private static final Map<UUID,Scan> scans=new HashMap<>();
    private static final Map<UUID,Long> notices=new HashMap<>();
    private FieldWork() {}

    static void leave(ServerPlayer p) {
        scans.remove(p.getUUID());
        notices.remove(p.getUUID());
    }
    static void clear() { scans.clear(); notices.clear(); }
    static void join(ServerPlayer p) { notices.put(p.getUUID(),0L); }
    static void sound(ServerPlayer p,RegistryObject<SoundEvent> s) {
        p.playNotifySound(s.get(),SoundSource.PLAYERS,0.65f,1);
    }
    private static void hint(ServerPlayer p,String text) {
        p.displayClientMessage(Component.literal(text),true);
    }
    static long event(long now) {
        long id=now/HOUR;
        return now%HOUR<900000 && !Market.eventClaimed(id)?id:0;
    }
    static boolean lost(String id,CompoundTag run,long now) {
        return EVENT.equals(id) && run.getInt("step")<2 && (event(now)==0 || event(now)!=run.getLong("event"));
    }
    static void broadcast(List<Card> cards,CompoundTag journal,long now) {
        if (event(now)==0 || journal.getCompound("active").contains(EVENT) || journal.getLong("done_"+EVENT)==day(now)) return;
        cards.add(new Card(AD,2,"Эфир • один груз","Крыша в «Тишине». Установи антенну без контракта. Личный заказ имеет приоритет. Кто первым заберёт груз, решает его судьбу.",0,
                Status.ACTIVE,0,List.of("Поймать сигнал • нужен свободный слот заданий"),"Вскрыть или продать за $65",
                now/HOUR*HOUR+900000,AD.equals(journal.getString("track")),ROOF.x(),ROOF.z(),ROOF.radius()));
    }
    static boolean canTrack(CompoundTag journal,String id,long now) {
        return AD.equals(id) && event(now)>0 && !journal.getCompound("active").contains(EVENT);
    }

    private static BlockPos target(CompoundTag run) {
        return SITES.get(Math.floorMod(run.getInt("site"),SITES.size()));
    }

    static Point pin(Job job,CompoundTag run,List<String> lines) {
        if (run.getInt("step")==0) return job.id().equals(COLD)?CLINIC:ROOF;
        var pos=target(run);
        lines.set(1,"ПКМ по грузу • "+pos.toShortString());
        return new Point(pos.getX(),pos.getZ(),4);
    }

    static boolean busy(CompoundTag active) {
        return FIELD.stream().anyMatch(active::contains);
    }
    private static String current(CompoundTag active) {
        for (String id:FIELD) if (active.contains(id)) return id;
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
        if (hand.is(Utopia.PACKAGE.get()) && p.isShiftKeyDown()) return open(p);
        if (!id.isEmpty() && Contracts.expired(Contracts.book.find(id),run,System.currentTimeMillis())) return false;
        if (hand.is(Utopia.RECEIVER.get()) && !level.getBlockState(pos).is(Utopia.CARGO.get())) {
            if (id.isEmpty() && journal.getLong("done_"+EVENT)==day(System.currentTimeMillis())) {
                hint(p,"Сегодня награда эфира уже получена"); return true;
            }
            if (id.isEmpty() && (event(System.currentTimeMillis())==0 || active.size()>=3)) {
                hint(p,"Нужна частота Бодяна или Спектра либо открытый эфир и свободный слот");
                return true;
            }
            if (id.equals(COLD) || run.getInt("step")!=0 || scans.containsKey(p.getUUID())) {
                hint(p,"Проверь текущую цель в планшете");
                return true;
            }
            var base=level.getBlockState(pos);
            var at=pos.above();
            if (face!=Direction.UP || pos.getY()<74 || !"TISHINA".equals(CityBoundaries.contractArea(level,pos.getX(),pos.getZ()))
                    || !base.isFaceSturdy(level,pos,Direction.UP) || base.is(net.minecraft.tags.BlockTags.LEAVES)
                    || !level.isEmptyBlock(at) || !level.isEmptyBlock(at.above()) || !level.isEmptyBlock(at.above(2))
                    || !level.canSeeSky(at) || !level.isUnobstructed(Utopia.ANTENNA.get().defaultBlockState(),at,net.minecraft.world.phys.shapes.CollisionContext.empty())) {
                hint(p,"Нужна ровная крыша в «Тишине» под открытым небом • пример −1 91 −275");
                return true;
            }
            if (level.setBlock(at,Utopia.ANTENNA.get().defaultBlockState(),Block.UPDATE_ALL)) {
                level.scheduleTick(at,Utopia.ANTENNA.get(),430);
                scans.put(p.getUUID(),new Scan(at,p.tickCount,id.isEmpty()?EVENT:id,id.isEmpty()?event(System.currentTimeMillis()):0));
                sound(p,Utopia.SCAN);
                hint(p,"Приём • держи антенну в руке и оставайся рядом 18 секунд");
            }
            return true;
        }
        if (id.equals(COLD) && run.getInt("step")==0 && CLINIC.contains(pos.getX(),pos.getZ())
                && hand.isEmpty() && p.isShiftKeyDown()) {
            lock(p,id,0);
            return true;
        }
        if (level.getBlockState(pos).is(Utopia.CARGO.get())) {
            if (run.getInt("step")==1 && target(run).equals(pos) && !lost(id,run,System.currentTimeMillis())) {
                take(p,id,pos);
            } else hint(p,"Нет сигнала этого груза");
            return true;
        }
        return false;
    }

    static void tick(ServerPlayer p,long now) {
        long air=event(now);
        var old=notices.put(p.getUUID(),air);
        if ((old==null && air!=0) || old!=null && old!=air) {
            if (air!=0) sound(p,Utopia.EVENT);
            Contracts.sync(p,air!=0?"Открытый эфир • «Тишина» • сигнал доступен всем":old==null?"":"Эфир закрыт");
        }
        var level=p.serverLevel();
        var active=PlayerWallet.journal(p).getCompound("active");
        var scan=scans.get(p.getUUID());
        if (scan!=null) {
            var pos=scan.pos;
            int age=p.tickCount-scan.started;
            boolean shared=scan.job.equals(EVENT);
            var job=Contracts.book.find(scan.job);
            boolean valid=shared?air!=0 && air==scan.event && !busy(active) && active.size()<3:
                    active.contains(scan.job) && !Contracts.expired(job,active.getCompound(scan.job),now)
                            && active.getCompound(scan.job).getInt("step")==0;
            if (!valid || !pos.closerToCenterThan(p.position(),7) || !p.getMainHandItem().is(Utopia.RECEIVER.get())
                    || !level.getBlockState(pos).is(Utopia.ANTENNA.get()) || p.containerMenu!=p.inventoryMenu) {
                scans.remove(p.getUUID());
                if (level.hasChunkAt(pos) && level.getBlockState(pos).is(Utopia.ANTENNA.get())) level.removeBlock(pos,false);
                hint(p,"Приём прерван • антенна сохранена");
            } else if (age>=360) {
                scans.remove(p.getUUID());
                if (lock(p,scan.job,scan.event))
                    level.setBlock(pos,Utopia.ANTENNA.get().defaultBlockState().setValue(FieldBlock.LOCKED,true),Block.UPDATE_ALL);
                else level.removeBlock(pos,false);
            } else {
                if (age/10==12 || age/10==24) sound(p,Utopia.SCAN);
                hint(p,"Поиск сигнала • "+((360-age+19)/20)+" с • не отходи дальше 7 м");
            }
        }
        var id=current(active);
        if (id.isEmpty()) return;
        var run=active.getCompound(id);
        if (run.getInt("step")!=1 || lost(id,run,now)) return;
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

    private static boolean lock(ServerPlayer p,String id,long air) {
        var j=PlayerWallet.journal(p).copy();
        var plan=new InventoryPlan(p.getInventory());
        var active=j.getCompound("active");
        if (id.equals(EVENT)) {
            if (air==0 || air!=event(System.currentTimeMillis()) || active.size()>=3 || busy(active)) return false;
            var fresh=new CompoundTag();
            fresh.putLong("day",day(System.currentTimeMillis()));
            fresh.putLong("event",air);
            j.remove("kept_"+EVENT);
            active.put(id,fresh);
            j.put("active",active);
        }
        var run=active.getCompound(id);
        int site=switch(id) {
            case EVENT -> 2+(int)(air%4);
            case "signal_market" -> 2+p.getRandom().nextInt(4);
            default -> p.getRandom().nextInt(2);
        };
        if (!id.equals(COLD)) {
            var stack=p.getMainHandItem();
            if (!stack.is(Utopia.RECEIVER.get())) return false;
            plan.set(p.getInventory().selected,stack.copyWithCount(stack.getCount()-1));
        }
        run.putInt("site",site);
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
        j.putLong("done_"+id,day(System.currentTimeMillis()));
        j.putBoolean("kept_"+id,true);
        if (Contracts.save(p,j,plan,PlayerWallet.balance(p),"Пломба сорвана • содержимое твоё, выплаты не будет")) sound(p,Utopia.ALT);
        return true;
    }
}
