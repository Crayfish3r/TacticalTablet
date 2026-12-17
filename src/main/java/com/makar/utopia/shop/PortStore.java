package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.boundary.CityBoundaries;
import com.makar.utopia.inventory.InventoryPlan;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

@Mod.EventBusSubscriber(modid=Utopia.MOD_ID)
public final class PortStore {
    static final String KEY="PortRental", DEBT="portDebt";
    static final String HINT="Открывает решётчатую дверь.\nЛокация: Порт\nГде находится дверь: Вход в здание - направо - прямо и до конца.";
    static final String LINE="Бодян: Если там что-то завалялось с прошлых лет, то можешь оставить себе.";
    private static BlockPos door;
    private static List<BlockPos> boxes;
    private PortStore() {}

    static void load(MinecraftServer server) {
        load(server.getWorldPath(new LevelResource("serverconfig")).resolve("utopia/port-store.json"));
    }

    static void load(Path file) {
        try {
            if (Files.notExists(file)) {
                Files.createDirectories(file.getParent());
                var tmp=Files.createTempFile(file.getParent(),"port-",".tmp");
                try {
                    Files.writeString(tmp,"{\"door\":[116,71,251],\"boxes\":[[114,71,253],[116,71,261],[117,71,253]]}\n");
                    Files.move(tmp,file,StandardCopyOption.ATOMIC_MOVE);
                } finally { Files.deleteIfExists(tmp); }
            }
            if (Files.size(file)>4096) throw new IOException("Oversized port config");
            var root=com.google.gson.JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            door=position(root.getAsJsonArray("door"));
            var list=new ArrayList<BlockPos>();
            for (var point:root.getAsJsonArray("boxes")) list.add(position(point.getAsJsonArray()));
            if (list.size()!=3 || new HashSet<>(list).size()!=3 || list.contains(door) || list.contains(door.above()))
                throw new IOException("Expected three different crate positions");
            boxes=List.copyOf(list);
            if (door.equals(new BlockPos(116,71,25))) {
                var backup=file.resolveSibling("port-store.before-048.json");
                var tmp=Files.createTempFile(file.getParent(),"port-",".tmp");
                try {
                    if (Files.notExists(backup)) {
                        Files.copy(file,tmp,StandardCopyOption.REPLACE_EXISTING);
                        Files.move(tmp,backup,StandardCopyOption.ATOMIC_MOVE);
                    }
                    root.getAsJsonArray("door").set(2,new com.google.gson.JsonPrimitive(251));
                    Files.writeString(tmp,root+"\n");
                    Files.move(tmp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                    door=new BlockPos(116,71,251);
                } finally { Files.deleteIfExists(tmp); }
            }
        } catch (IOException|RuntimeException ex) { throw new IllegalStateException("Проверьте "+file,ex); }
    }

    private static BlockPos position(com.google.gson.JsonArray a) {
        if (a.size()!=3) throw new IllegalArgumentException("Expected x,y,z");
        var pos=new BlockPos(a.get(0).getAsBigDecimal().intValueExact(),a.get(1).getAsBigDecimal().intValueExact(),
                a.get(2).getAsBigDecimal().intValueExact());
        if (Math.abs((long)pos.getX())>29999984 || Math.abs((long)pos.getZ())>29999984
                || pos.getY() < -2032 || pos.getY()>2030) throw new IllegalArgumentException("Port coordinates");
        return pos;
    }

    static CompoundTag run(CompoundTag journal) { return journal.getCompound("active").getCompound("junk"); }

    static boolean rental(ItemStack stack) {
        return stack.is(QuestItem.PORT_KEYCARD.item()) && stack.hasTag() && stack.getTag().hasUUID(KEY);
    }

    static int card(ServerPlayer p,CompoundTag run) {
        if (run.hasUUID(KEY)) for (int i=0;i<p.getInventory().getContainerSize();i++) {
            var stack=p.getInventory().getItem(i);
            if (rental(stack) && run.getUUID(KEY).equals(stack.getTag().getUUID(KEY))) return i;
        }
        return -1;
    }

    static boolean issue(ServerPlayer p,CompoundTag journal,InventoryPlan plan) {
        var lease=Market.port();
        if (journal.getBoolean(DEBT) || lease!=null && lease.live(System.currentTimeMillis())) {
            p.displayClientMessage(Component.literal("Бодян: Сначала нужно закрыть предыдущую аренду."),true);
            return false;
        }
        var run=run(journal);
        UUID id=ContractAttempt.ensure(run);
        run.putUUID(KEY,id);
        run.putBoolean("bonus",PortLease.extra(journal.getInt("rep_HILL")));
        var key=new ItemStack(QuestItem.PORT_KEYCARD.item());
        key.getOrCreateTag().putUUID(KEY,id);
        if (plan.add(key)) return true;
        p.displayClientMessage(Component.literal("Освободи место под карту Порта"),true);
        return false;
    }

    static void returned(ServerPlayer p,CompoundTag journal,InventoryPlan plan,boolean overdue) {
        var run=run(journal);
        if (!run.hasUUID(KEY)) return;
        int slot=card(p,run);
        if (slot>=0) plan.set(slot,ItemStack.EMPTY);
        if (PortLease.owes(overdue,slot>=0)) journal.putBoolean(DEBT,true);
    }

    static boolean blocked(ServerPlayer p) {
        var j=PlayerWallet.journal(p);
        var run=run(j);
        return j.getBoolean(DEBT) || run.hasUUID(KEY)
                && (run.getLong("until")<=System.currentTimeMillis() || card(p,run)<0);
    }

    static boolean collectDebt(ServerPlayer p) {
        if (!blocked(p)) return false;
        long now=System.currentTimeMillis();
        var j=PlayerWallet.journal(p).copy();
        var run=run(j);
        if (run.hasUUID(KEY) && run.getLong("until")<=now) {
            Contracts.settleExpired(p,now);
            return true;
        }
        if (!Contracts.confirmPortPayment(p,now)) {
            p.sendSystemMessage(Component.literal("Бодян: За карту с тебя $30. Shift + ПКМ в течение 15 с — оплатить."
                    +(run.hasUUID(KEY)?" Можешь вернуть карту до срока или оплатить и отменить заказ.":"")));
            return true;
        }
        long balance=PlayerWallet.balance(p);
        if (balance<3000) {
            p.sendSystemMessage(Component.literal("Бодян: Не хватает денег. Долг за карту — $30."));
            return true;
        }
        j.remove(DEBT);
        String loss="";
        if (run.hasUUID(KEY)) {
            ContractOutcome.CANCELLED.apply(j,"junk",now);
            loss=Contracts.penalty(j,Shop.Station.HILL,Contracts.CANCEL_REPUTATION);
        }
        Contracts.save(p,j,new InventoryPlan(p.getInventory()),balance-3000,"Карта Порта • долг погашен −$30"+loss);
        return true;
    }

    static boolean unlock(ServerPlayer p,BlockPos pos,ItemStack stack) {
        var level=p.serverLevel();
        var lease=Market.port();
        long now=System.currentTimeMillis();
        if (!CityBoundaries.isLesetsk(level) || !pos.equals(door) || !pos.closerToCenterThan(p.position(),7)
                || !rental(stack) || lease==null || !lease.fits(stack.getTag().getUUID(KEY),now)) {
            p.displayClientMessage(Component.literal("Нужна действующая карта Порта"),true);
            return false;
        }
        if (!lease.stocked()) {
            for (int i=0;i<3;i++) {
                if (i==lease.spare() && !lease.bonus()) continue;
                var state=level.getBlockState(boxes.get(i));
                if (!state.isAir() && !state.is(Utopia.PINE.get()) && !state.is(Utopia.LIMITED.get())
                        && !state.is(Utopia.INDUSTRIAL_CRATE.get())) {
                    Utopia.LOGGER.warn("Port crate position occupied: {}",boxes.get(i));
                    p.sendSystemMessage(Component.literal("Место для груза занято. Обратитесь к администратору."));
                    return false;
                }
            }
            if (!Market.updatePort(lease.open())) {
                p.sendSystemMessage(Component.literal("Не удалось сохранить состояние склада."));
                return false;
            }
            refresh(level);
        }
        return true;
    }

    public static boolean at(ServerLevel level,BlockPos pos) {
        return boxes!=null && boxes.contains(pos) && CityBoundaries.isLesetsk(level);
    }

    public static boolean pry(ServerPlayer p,BlockPos pos) {
        if (!at(p.serverLevel(),pos)) return false;
        var lease=Market.port();
        int slot=boxes.indexOf(pos);
        if (p.isSpectator() || !p.isAlive()
                || !pos.closerToCenterThan(p.position(),6) || lease==null || slot==lease.spare()
                || !lease.available(slot,System.currentTimeMillis()) || !PlayerWallet.initialize(p)) return false;
        int amount=lease.amount(slot);
        var powder=new ItemStack(Items.GUNPOWDER,amount);
        Contracts.markFound(powder);
        powder.getOrCreateTag().putUUID(KEY,lease.id());
        var plan=new InventoryPlan(p.getInventory());
        if (!plan.add(powder)) {
            p.displayClientMessage(Component.literal("Освободи место под порох • "+amount+" шт."),true);
            return false;
        }
        var j=PlayerWallet.journal(p).copy();
        j.putUUID("portPickup",lease.id());
        j.putInt("portSlot",slot);
        return Contracts.save(p,j,plan,PlayerWallet.balance(p),"Склад • "+amount+" пороха");
    }

    public static boolean allowRare(ServerLevel level,BlockPos pos) {
        var lease=Market.port();
        if (lease==null || !CityBoundaries.isLesetsk(level) || !boxes.contains(pos)) return true;
        int slot=boxes.indexOf(pos);
        long now=System.currentTimeMillis();
        return slot==lease.spare() && lease.available(slot,now) && Market.updatePort(lease.take(slot,now));
    }

    @SubscribeEvent public static void tick(TickEvent.LevelTickEvent e) {
        if (e.phase==TickEvent.Phase.END && e.level instanceof ServerLevel level && level.getGameTime()%20==0
                && door!=null && CityBoundaries.isLesetsk(level)) refresh(level);
    }

    static void refresh(ServerLevel level) {
        var lease=Market.port();
        long now=System.currentTimeMillis();
        boolean live=lease!=null && lease.live(now);
        if (Antennas.loaded(level,door)) {
            var state=level.getBlockState(door);
            if (state.isAir() && level.getBlockState(door.above()).isAir()
                    && level.getBlockState(door.below()).isFaceSturdy(level,door.below(),Direction.UP)) {
                var lower=Utopia.JAIL_DOOR.get().defaultBlockState().setValue(DoorBlock.FACING,Direction.SOUTH)
                        .setValue(DoorBlock.HINGE,net.minecraft.world.level.block.state.properties.DoorHingeSide.LEFT);
                if (level.setBlock(door,lower,2))
                    level.setBlockAndUpdate(door.above(),lower.setValue(DoorBlock.HALF,DoubleBlockHalf.UPPER));
            } else if (state.is(Utopia.JAIL_DOOR.get()) && state.getValue(DoorBlock.OPEN) && (!live || !lease.stocked())) {
                ((DoorBlock)state.getBlock()).setOpen(null,level,state,door,false);
            }
        }
        if (lease==null) return;
        for (int i=0;i<3;i++) {
            var pos=boxes.get(i);
            if (!Antennas.loaded(level,pos)) continue;
            var state=level.getBlockState(pos);
            boolean rare=i==lease.spare();
            boolean present=lease.available(i,now);
            boolean opened=live && lease.stocked() && (lease.taken() & (1<<i))!=0;
            if (state.is(Utopia.PINE.get()) || state.is(Utopia.LIMITED.get()) || state.is(Utopia.INDUSTRIAL_CRATE.get())) {
                if (opened && !state.is(Utopia.PINE.get())) continue;
                if (!present) {
                    level.removeBlock(pos,false);
                    continue;
                }
            } else if (!state.isAir()) continue;
            if (present) {
                var desired=rare?Utopia.LIMITED.get().defaultBlockState()
                        :Utopia.INDUSTRIAL_CRATE.get().defaultBlockState();
                if (state!=desired) level.setBlockAndUpdate(pos,desired);
            }
        }
    }
}
