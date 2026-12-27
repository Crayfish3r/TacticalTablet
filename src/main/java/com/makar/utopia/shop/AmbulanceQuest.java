package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.boundary.AmbulanceBandit;
import com.makar.utopia.boundary.CityBoundaries;
import com.makar.utopia.crate.PineCrate;
import com.makar.utopia.inventory.InventoryPlan;
import com.makar.utopia.survival.Supplies;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.makar.utopia.shop.ContractBook.AMBULANCE;
import static com.makar.utopia.shop.ContractMechanics.hint;

/** Personal progress on shared map blocks. No world container is filled or emptied. */
@Mod.EventBusSubscriber(modid=Utopia.MOD_ID)
public final class AmbulanceQuest {
    public static boolean enabled;
    public static final String BANDIT_TAG="AmbulanceBanditTag";
    static final BlockPos MARKER=new BlockPos(206,74,-270);
    private static final BlockPos DOOR=new BlockPos(203,71,-271);
    private static final BlockPos BARREL=new BlockPos(215,72,-273);
    private static final BlockPos CRATE=new BlockPos(206,72,-271);
    static final String NEXT="ambulanceNext";
    private static final String ITEM="AmbulanceOrder";
    static final long COOLDOWN=180*ContractBook.MINUTE;
    static final String ACCEPT="ambulance_accept", DECLINE="ambulance_decline", GIVE="ambulance_give";
    private static final String ASK="На дороге бросили скорую. В ней ящик с редкими лекарствами, он мне нужен срочно. Однако машина не просто так стоит... Заблокировал кто-то. Разберешься с этим?";
    private static final String REPLY="Я тут немного зае##лся таскать лекарства для вас, а водку от меня прячут. Вот приходится другим отдуваться...";
    private static final Delivery.Option HAND_IN=new Delivery.Option(GIVE,"Забрал. Ради этого я рисковал жизнью?!");
    private static final int ARRIVE=0, SEARCH=1, UNLOCK=2, LOOT=3, RETURN=4;
    private static final int BOTTLES=3;
    private AmbulanceQuest() {}

    static CompoundTag run(CompoundTag journal) { return journal.getCompound("active").getCompound(AMBULANCE); }

    static boolean available(CompoundTag journal,long now) {
        return journal.getInt("rep_MEDICAL")>=100 && now>=journal.getLong(NEXT)
                && !journal.getCompound("active").contains(AMBULANCE)
                && ContractMechanics.personalSlots(journal)<3;
    }

    private static boolean live(CompoundTag run,long now) {
        return run.hasUUID(ContractAttempt.KEY) && run.hasUUID(DocRules.KEY)
                && ContractAttempt.matches(run,run.getUUID(DocRules.KEY)) && now<run.getLong("until");
    }

    static boolean returning(CompoundTag journal,long now) {
        var run=run(journal);
        return live(run,now) && run.getInt("step")==RETURN;
    }

    static Delivery.Option option(ServerPlayer p,CompoundTag journal) {
        if (!Contracts.eligible(p)) return null;
        long now=System.currentTimeMillis();
        if (returning(journal,now)) return HAND_IN;
        return enabled && NewPlayerExperience.canStart(journal) && Contracts.offerTier(journal,"MEDICAL")>=2 && available(journal,now)
                ?new Delivery.Option(AMBULANCE,"Срочная заправка • 20 мин"):null;
    }

    static Delivery.Scene scene(Delivery.Option option) {
        if (option.id().equals(GIVE)) return new Delivery.Scene("…",List.of(HAND_IN));
        return new Delivery.Scene(ASK,List.of(new Delivery.Option(ACCEPT,"Принять"),
                new Delivery.Option(DECLINE,"Отказать")));
    }

    static boolean decline(CompoundTag journal,long now) {
        if (!available(journal,now)) return false;
        TransactionService.reputation(journal,"MEDICAL",-30);
        TransactionService.reputation(journal,"HILL",15);
        journal.putLong(NEXT,now+COOLDOWN);
        return true;
    }

    static void choose(ServerPlayer p,ShopMenu menu,String action) {
        if (!Contracts.eligible(p) || p.containerMenu!=menu || !menu.stillValid(p)
                || menu.trader().shop()!=Shop.Station.MEDICAL || !menu.getCarried().isEmpty()) return;
        long now=System.currentTimeMillis();
        var next=TransactionService.journal(p);
        var plan=new InventoryPlan(p.getInventory());
        var job=Contracts.book.find(AMBULANCE);
        if (GIVE.equals(action)) {
            if (!returning(next,now)) return;
            if (bottles(p,run(next),plan)!=BOTTLES) {
                Contracts.error(p,"Принесите все три бутылки из скорой");
                return;
            }
            long balance=TransactionService.balance(p), amount=job.dollars()*100L;
            if (balance>Long.MAX_VALUE-amount) { Contracts.error(p,"Достигнут предел баланса"); return; }
            TransactionService.reputation(next,"MEDICAL",job.reputation());
            TransactionService.reputation(next,"HILL",-10);
            if (TransactionService.finish(p,next,plan,balance+amount,AMBULANCE,ContractOutcome.SUCCESS,now,
                    "Срочная заправка • $20 • +30 реп. Дока • −10 реп. Бодяна").ok()) {
                menu.report(REPLY);
                FieldWork.sound(p,Utopia.TRADE);
            }
            return;
        }
        if (!NewPlayerExperience.canStart(next)) { NewPlayerExperience.hint(p,NewPlayerExperience.LOCKED); return; }
        if (!enabled || Contracts.offerTier(next,"MEDICAL")<2 || !available(next,now)) return;
        if (DECLINE.equals(action) && decline(next,now)) {
            TransactionService.progress(p,next,plan,"Отказ • −30 реп. Дока • +15 реп. Бодяна");
        } else if (ACCEPT.equals(action) && Contracts.accept(p,next,job,now)) {
            var run=run(next);
            run.putUUID(DocRules.KEY,run.getUUID(ContractAttempt.KEY));
            if (TransactionService.progress(p,next,plan,"Срочная заправка • метка в планшете").ok()) {
                menu.report("Удачи!");
                FieldWork.sound(p,Utopia.NOTICE);
            }
        }
    }

    static ContractNetwork.Card card(ServerPlayer p,CompoundTag journal,ContractBook.Job job,boolean done) {
        var run=run(journal);
        int step=done?5:run.getInt("step");
        var lines=new ArrayList<String>();
        job.steps().forEach(s->lines.add(s.text()));
        int count=step==RETURN?bottles(p,run,null):0;
        lines.add(step==RETURN?"Передайте Доку водку • "+count+"/3":"Вернитесь к Доку");
        var point=done?null:step==RETURN?Contracts.location("MEDICAL")
                :new ContractBook.Point(MARKER.getX(),MARKER.getZ(),5);
        var status=done?ContractNetwork.Status.DONE:count==BOTTLES?ContractNetwork.Status.READY:ContractNetwork.Status.ACTIVE;
        return new ContractNetwork.Card(AMBULANCE,1,job.title(),job.brief(),0,status,step,List.copyOf(lines),
                "$20 • +30 реп. Дока • −10 реп. Бодяна",done?0:run.getLong("until"),
                AMBULANCE.equals(journal.getString("track")),point==null?0:point.x(),point==null?0:point.z(),point==null?0:point.radius());
    }

    private static ItemStack bind(ItemStack item,CompoundTag run) {
        var tag=item.getOrCreateTag();
        tag.putUUID(DocRules.KEY,run.getUUID(ContractAttempt.KEY));
        tag.putBoolean(ITEM,true);
        return item;
    }

    public static boolean bound(ItemStack stack) {
        var tag=stack.getTag();
        return tag!=null && tag.getBoolean(ITEM) && tag.hasUUID(DocRules.KEY);
    }

    private static int bottles(ServerPlayer p,CompoundTag run,InventoryPlan plan) {
        int count=0;
        var inventory=p.getInventory();
        for (int i=0;i<inventory.getContainerSize() && count<BOTTLES;i++) {
            var stack=inventory.getItem(i);
            if (!stack.is(Supplies.VODKA.get()) || !bound(stack) || !DocJobs.belongs(stack.getTag(),run)) continue;
            int n=Math.min(stack.getCount(),BOTTLES-count);
            if (plan!=null) plan.set(i,n==stack.getCount()?ItemStack.EMPTY:stack.copyWithCount(stack.getCount()-n));
            count+=n;
        }
        return count;
    }

    static boolean use(ServerPlayer p,BlockPos pos,Direction face,BlockState state) {
        boolean door=pos.equals(DOOR) || pos.equals(DOOR.above());
        if (!door && !pos.equals(BARREL) && !pos.equals(CRATE)) return false;
        var journal=PlayerWallet.journal(p);
        var run=run(journal);
        if (!live(run,System.currentTimeMillis())) return false;
        int step=run.getInt("step");
        if (door && state.is(Utopia.JAIL_DOOR.get())) {
            if (step==ARRIVE) arrive(p);
            else if (step==SEARCH) hint(p,"Ключи должны быть где-то рядом!");
            else if (step==UNLOCK) unlock(p,run);
            else open(p.serverLevel(),p,true);
            return true;
        }
        if (pos.equals(BARREL) && state.is(Blocks.BARREL)) {
            if (step==SEARCH) {
                var plan=new InventoryPlan(p.getInventory());
                var key=bind(new ItemStack(QuestItem.MASTER_KEY.item()),run);
                key.setHoverName(Component.literal("Ключи от скорой"));
                if (!plan.add(key)) { hint(p,"Освободите место для ключей"); return true; }
                ContractMechanics.advanceField(p,AMBULANCE,SEARCH,TransactionService.journal(p),plan,"Ключи от скорой найдены");
            } else hint(p,step==ARRIVE?"Сначала осмотрите скорую":"Ключи уже взяты");
            return true;
        }
        if (pos.equals(CRATE) && state.is(Utopia.PINE.get()) && !PineCrate.identity(p.serverLevel(),pos).delivery()) {
            if (step==LOOT) take(p,run);
            else hint(p,step==RETURN?"Ящик пуст":"Сначала откройте дверь скорой");
            return true;
        }
        return false;
    }

    private static boolean arrive(ServerPlayer p) {
        if (ContractMechanics.advanceField(p,AMBULANCE,ARRIVE,TransactionService.journal(p),
                new InventoryPlan(p.getInventory()),"Ключи должны быть где-то рядом!").ok()) {
            hint(p,"Не понял.");
            p.sendSystemMessage(Component.literal("Подсказка • Ключи должны быть где-то рядом!"));
            return true;
        }
        return false;
    }

    static boolean tick(ServerPlayer p,long now) {
        var active=PlayerWallet.journal(p).getCompound("active");
        if (!active.contains(AMBULANCE)) return true;
        var run=active.getCompound(AMBULANCE);
        if (run.getInt("step")==ARRIVE && live(run,now) && DOOR.closerToCenterThan(p.position(),3)
                && p.containerMenu==p.inventoryMenu && p.inventoryMenu.getCarried().isEmpty()
                && Antennas.loaded(p.serverLevel(),DOOR) && intact(p.serverLevel())) return arrive(p);
        return true;
    }

    private static boolean intact(ServerLevel level) {
        var bottom=level.getBlockState(DOOR);
        var top=level.getBlockState(DOOR.above());
        return bottom.is(Utopia.JAIL_DOOR.get()) && top.is(Utopia.JAIL_DOOR.get())
                && bottom.getValue(DoorBlock.HALF)==DoubleBlockHalf.LOWER
                && top.getValue(DoorBlock.HALF)==DoubleBlockHalf.UPPER;
    }

    private static void unlock(ServerPlayer p,CompoundTag run) {
        var key=p.getMainHandItem();
        if (!key.is(QuestItem.MASTER_KEY.item()) || !bound(key) || !DocJobs.belongs(key.getTag(),run)) {
            hint(p,"Возьмите ключи от скорой в основную руку");
            return;
        }
        if (!intact(p.serverLevel())) { hint(p,"Дверь повреждена"); return; }
        var plan=new InventoryPlan(p.getInventory());
        plan.set(p.getInventory().selected,ItemStack.EMPTY);
        if (ContractMechanics.advanceField(p,AMBULANCE,UNLOCK,TransactionService.journal(p),plan,"Дверь открыта").ok())
            open(p.serverLevel(),p,true);
    }

    static boolean door(BlockPos bottom) { return DOOR.equals(bottom); }

    private static void open(ServerLevel level,ServerPlayer player,boolean open) {
        if (!intact(level)) return;
        var state=level.getBlockState(DOOR);
        if (state.getValue(DoorBlock.OPEN)!=open)
            ((JailDoor)state.getBlock()).setOpen(player,level,state,DOOR,open);
    }

    // Only the physical door is shared. Each player still needs their own verified unlock.
    @SubscribeEvent public static void closeDoor(TickEvent.LevelTickEvent event) {
        if (event.phase!=TickEvent.Phase.END || !(event.level instanceof ServerLevel level)
                || level.getGameTime()%20!=0 || !CityBoundaries.isLesetsk(level) || !Antennas.loaded(level,DOOR)) return;
        var state=level.getBlockState(DOOR);
        if (!state.is(Utopia.JAIL_DOOR.get()) || !state.getValue(DoorBlock.OPEN)) return;
        long now=System.currentTimeMillis();
        for (var player:level.players()) {
            if (!DOOR.closerToCenterThan(player.position(),12)) continue;
            // A cancellation or deadline must not lock somebody inside the vehicle.
            if (CRATE.closerToCenterThan(player.position(),4)) return;
            var run=run(PlayerWallet.journal(player));
            if (live(run,now) && run.getInt("step")>=LOOT) return;
        }
        open(level,null,false);
    }

    private static void take(ServerPlayer p,CompoundTag run) {
        var plan=new InventoryPlan(p.getInventory());
        if (!plan.add(bind(new ItemStack(Supplies.VODKA.get(),BOTTLES),run))) {
            hint(p,"Освободите место для находки");
            return;
        }
        var attempt=run.getUUID(ContractAttempt.KEY);
        if (!enabled || !AmbulanceBandit.spawn(p,attempt)) {
            hint(p,"Не удалось забрать груз. Попробуйте ещё раз");
            return;
        }
        boolean saved=false;
        try {
            saved=ContractMechanics.advanceField(p,AMBULANCE,LOOT,TransactionService.journal(p),plan,"В ящике • 3 бутылки водки").ok();
        } finally {
            if (!saved) AmbulanceBandit.remove(p.serverLevel(),attempt);
        }
        if (saved) {
            hint(p,"Что за звук?");
            AmbulanceBandit.attack(p,attempt);
        }
    }

    public static boolean ambushed(ServerPlayer p,UUID attempt) {
        var journal=PlayerWallet.journal(p);
        return returning(journal,System.currentTimeMillis()) && ContractAttempt.matches(run(journal),attempt);
    }
}
