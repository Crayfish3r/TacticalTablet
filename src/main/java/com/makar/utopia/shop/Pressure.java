package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.boundary.CityBoundaries;
import com.makar.utopia.inventory.InventoryPlan;
import com.makar.utopia.survival.Supplies;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import java.util.*;

@Mod.EventBusSubscriber(modid=Utopia.MOD_ID)
public final class Pressure {
    public static boolean enabled;
    static final String KEY="PressureRun";
    static final String ID="pressure";
    static final String INTRO="Слушай, мне доложили, что на 4-м этаже дома неподалёку слышны странные звуки...\n\nМожешь сходить проверить, что там такое?..";
    static final String REPLY="Тут столько лет уже никто не живёт, какая к чёрту квартира на четвёртом этаже... Ну впрочем... Ладно...";
    public static final BlockPos DOOR=new BlockPos(152,81,-68);
    static final StoryBook.Document NOTE=new StoryBook.Document("Записка Бодяну","От ребят с обхода","",
            "Бодян, это высокий панельный дом. Стены внутри подъезда жёлтого цвета, весёлые такие... Слышно с четвёртого этажа. Дальше мы не пошли.","");
    private static final List<BlockPos> BARRELS=List.of(new BlockPos(152,83,-75),new BlockPos(152,83,-74),
            new BlockPos(152,83,-73),new BlockPos(148,81,-71),new BlockPos(148,81,-75));
    private static final String LOOT="UtopiaArtistLoot";
    private Pressure() {}

    static CompoundTag run(CompoundTag journal) { return journal.getCompound("active").getCompound(ID); }

    static boolean issue(ServerPlayer p,CompoundTag journal,InventoryPlan plan,boolean admin) {
        var current=Market.pressure();
        if (!enabled || current!=null && current.live(System.currentTimeMillis())) {
            p.sendSystemMessage(Component.literal(enabled?"Бодян: Я уже отправил человека.":"Нужны Tactical NPC AI и TaCZ."));
            return false;
        }
        var run=run(journal);
        UUID id=ContractAttempt.ensure(run);
        run.putUUID(KEY,id);
        run.putBoolean("briefed",admin);
        var note=new ItemStack(QuestItem.COURIER_NOTE.item());
        note.getOrCreateTag().putUUID(KEY,id);
        note.setHoverName(Component.literal("Записка Бодяну"));
        if (plan.add(note)) return true;
        p.sendSystemMessage(Component.literal("Освободи место под записку."));
        return false;
    }

    static void takeNote(ServerPlayer p,CompoundTag run,InventoryPlan plan) {
        if (!run.hasUUID(KEY)) return;
        for (int i=0;i<p.getInventory().getContainerSize();i++) {
            var item=p.getInventory().getItem(i);
            if (item.is(QuestItem.COURIER_NOTE.item()) && item.hasTag() && item.getTag().hasUUID(KEY)
                    && run.getUUID(KEY).equals(item.getTag().getUUID(KEY))) plan.set(i,ItemStack.EMPTY);
        }
    }

    static Delivery.Scene scene(CompoundTag run) {
        if (!run.hasUUID(KEY) || run.getLong("until")<=System.currentTimeMillis()) return null;
        if (run.getInt("step")==1) return new Delivery.Scene("Ну что там? Всё чисто?",
                List.of(new Delivery.Option("pressure_done","Ну знаешь... Хотя впрочем, да. Ничего особенного...")));
        if (!run.getBoolean("briefed")) return new Delivery.Scene(
                INTRO,
                List.of(new Delivery.Option("pressure_yes","Да, конечно, не вопрос.")));
        return null;
    }

    public static boolean killed(ServerPlayer p,PressureRun current) {
        var j=PlayerWallet.journal(p).copy();
        var run=run(j);
        if (!PlayerOwners.matches(current.owner(),p) || !current.searching(System.currentTimeMillis())
                || !run.hasUUID(KEY) || !current.id().equals(run.getUUID(KEY)) || run.getInt("step")!=0) return false;
        run.putInt("step",1);
        return Contracts.save(p,j,new InventoryPlan(p.getInventory()),PlayerWallet.balance(p),"Вернитесь к Бодяну");
    }

    public static boolean barrel(BlockPos pos) { return BARRELS.contains(pos); }
    public static boolean accessible(ServerLevel level) {
        var current=Market.pressure();
        return CityBoundaries.isLesetsk(level) && current!=null && current.loot(System.currentTimeMillis());
    }

    @SubscribeEvent public static void tick(TickEvent.LevelTickEvent e) {
        if (e.phase!=TickEvent.Phase.END || !(e.level instanceof ServerLevel level)
                || level.getGameTime()%20!=0 || !CityBoundaries.isLesetsk(level)) return;
        var current=Market.pressure();
        if (current!=null) barrels(level,current,System.currentTimeMillis());
    }

    static void barrels(ServerLevel level,PressureRun current,long now) {
        for (int i=0;i<BARRELS.size();i++) {
            var pos=BARRELS.get(i);
            if (!level.hasChunkAt(pos)) continue;
            if (current.loot(now) && level.getBlockState(pos).isAir())
                level.setBlockAndUpdate(pos,Blocks.BARREL.defaultBlockState());
            if (!(level.getBlockEntity(pos) instanceof BarrelBlockEntity barrel)) continue;
            var data=barrel.getPersistentData();
            if (data.hasUUID(LOOT)) {
                if (current.loot(now) && current.id().equals(data.getUUID(LOOT))) continue;
                var old=data.getUUID(LOOT);
                for (int slot=0;slot<barrel.getContainerSize();slot++) {
                    var tag=barrel.getItem(slot).getTag();
                    if (tag!=null && tag.hasUUID(LOOT) && old.equals(tag.getUUID(LOOT))) barrel.removeItemNoUpdate(slot);
                }
                data.remove(LOOT);
                barrel.setChanged();
            }
            if (!current.loot(now)) continue;
            var slots=new ArrayList<Integer>();
            for (int slot=0;slot<barrel.getContainerSize();slot++) if (barrel.getItem(slot).isEmpty()) slots.add(slot);
            var contents=current.drinks().get(i);
            if (slots.size()<contents.size()) continue;
            Collections.shuffle(slots);
            var drinks=List.of(Supplies.ENERGY_DRINK,Supplies.MONSTER_WHITE,Supplies.MONSTER_ORIGINAL,Supplies.MONSTER_VR45);
            for (int n=0;n<contents.size();n++) {
                var item=new ItemStack(drinks.get(contents.get(n)).get());
                item.getOrCreateTag().putUUID(LOOT,current.id());
                barrel.setItem(slots.get(n),item);
            }
            data.putUUID(LOOT,current.id());
            barrel.setChanged();
        }
    }
}
