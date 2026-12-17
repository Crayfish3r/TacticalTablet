package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.crate.CrateDrops;
import com.makar.utopia.inventory.InventoryPlan;
import com.makar.utopia.survival.Supplies;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.Arrays;
import java.util.List;

import static com.makar.utopia.shop.ContractMechanics.hint;
import static com.makar.utopia.shop.BodyanRules.*;

final class BodyanJobs {
    private static final String CALL="quietCall", DEBT="quietBetrayal", DECLINED="quietDeclined";
    private static final String LATER="quietLaterPenalties";
    private static final String CARGO=ContractItems.CARGO;
    private BodyanJobs() {}

    private static CompoundTag run(CompoundTag journal,String id) {
        return journal.getCompound("active").getCompound(id);
    }

    private static boolean live(CompoundTag run,String id,long now) {
        return !run.isEmpty() && !Contracts.expired(Contracts.book.find(id),run,now);
    }

    static boolean use(ServerPlayer p,BlockPos pos,Direction face,BlockState state) {
        int x=pos.getX(), z=pos.getZ();
        boolean stocks=p.isShiftKeyDown() && p.getMainHandItem().isEmpty() && state.is(Utopia.PINE.get()) && port(x,z);
        if (!stocks && !(state.is(Blocks.BARREL) && QUIET_AREA.contains(x,z))) return false;
        String id=stocks?"stocks":"quiet";
        long now=System.currentTimeMillis();
        var journal=TransactionService.journal(p);
        var run=run(journal,id);
        if (!live(run,id,now)) return false;
        if (stocks) count(p,pos,journal,run);
        else search(p,pos,journal,run,now);
        return true;
    }


    private static void count(ServerPlayer p,BlockPos pos,CompoundTag journal,CompoundTag run) {
        if (StockBatch.legacyDone(run)) { hint(p,"Прежний заказ выполнен • вернитесь к Бодяну"); return; }
        if (StockBatch.needsMigration(run)) { hint(p,"Партия ещё проверяется"); return; }
        int index=StockBatch.slot(p.serverLevel(),run,pos);
        if (index<0) { hint(p,"Этот ящик не из вашей партии"); return; }
        var seen=StockBatch.seen(run);
        if (seen.get(index)) { hint(p,"Уже учтён • всего посчитано "+seen.cardinality()); return; }
        seen.set(index);
        run.putLongArray("seen",seen.toLongArray());
        run.putInt("step",1);
        run.putInt("count",seen.cardinality());
        Contracts.commit(p,journal,new InventoryPlan(p.getInventory()),"Складские остатки • "+seen.cardinality()+"/"+run.getLongArray("batch").length+" • ПКМ без Shift — взять груз");
    }

    static boolean migrateStocks(ServerPlayer p,CompoundTag current) {
        var old=run(current,"stocks");
        if (!StockBatch.needsMigration(old)) return true;
        if (CrateDrops.portPines(p.serverLevel())==null) return true;
        var next=current.copy();
        var copy=run(next,"stocks");
        if (!StockBatch.bind(p.serverLevel(),copy,true)) return false;
        if (!next.contains("stocksBefore052")) next.put("stocksBefore052",old.copy());
        int count=StockBatch.seen(copy).cardinality();
        copy.putInt("count",count);
        copy.putInt("step",count>0?1:0);
        return Contracts.commit(p,next,new InventoryPlan(p.getInventory()),"");
    }

    private static ItemStack trinket(ServerPlayer p) {
        return switch(p.getRandom().nextInt(5)) {
            case 0 -> new ItemStack(Items.STRING);
            case 1 -> new ItemStack(Items.PAPER,2);
            case 2 -> new ItemStack(Items.IRON_NUGGET,2);
            case 3 -> new ItemStack(Items.APPLE);
            default -> new ItemStack(Supplies.HARDTACK.get(),2);
        };
    }

    private static void search(ServerPlayer p,BlockPos pos,CompoundTag journal,CompoundTag run,long now) {
        int index=BARRELS.indexOf(new Barrel(pos.getX(),pos.getY(),pos.getZ()));
        if (index<0) { hint(p,"Бочка пуста"); return; }
        if (!run.contains("stash")) run.putInt("stash",p.getRandom().nextInt(BARRELS.size()));
        boolean found=index==run.getInt("stash") && !run.hasUUID(CARGO);
        // Keep incidental loot claimed across cancellation and reacceptance within the same rotation.
        long period=run.contains("acceptedPeriod")?run.getLong("acceptedPeriod")
                :ContractBook.rotationAt(run.getLong("until")-35*ContractBook.MINUTE);
        int mask=journal.getLong("quietPeriod")==period?journal.getInt("quietLoot"):0;
        boolean loot=(mask & (1<<index))==0;
        if (!found && !loot) { hint(p,"Здесь уже пусто"); return; }
        var plan=new InventoryPlan(p.getInventory());
        String notice="";
        if (found) {
            var cargo=QuestItem.cargo("quiet");
            if (!ContractItems.issue(plan,run,cargo)) { hint(p,"Освободите место для тайника"); return; }
            run.putInt("step",1);
            if (!run.getBoolean(DECLINED)) run.putLong(CALL,now+10000+p.getRandom().nextInt(5001));
            notice="Тайник найден • можно сдать Бодяну или продолжить поиск";
        }
        if (loot) {
            var item=trinket(p);
            Contracts.markFound(item);
            if (plan.add(item)) {
                journal.putLong("quietPeriod",period);
                journal.putInt("quietLoot",mask | (1<<index));
                notice+=(found?" • ":"В бочке • ")+item.getHoverName().getString()+" ×"+item.getCount();
            } else if (found) {
                notice+=" • мелочь осталась в бочке";
            } else {
                hint(p,"Освободите место для находок");
                return;
            }
        }
        Contracts.commit(p,journal,plan,notice);
    }

    static String objective(CompoundTag run) {
        if (run.getBoolean("called")) return "ПКМ со свёртком в руке — ответить Спектру или вскрыть тайник";
        return "Отнеси свёрток Бодяну. Остальные бочки ещё можно проверить";
    }

    private static void schedulePenalty(CompoundTag journal,long deadline) {
        if (journal.getLong(DEBT)<=0) journal.putLong(DEBT,deadline);
        else {
            // A second rotation can begin before the first five-minute delay has elapsed.
            var later=journal.getLongArray(LATER);
            var appended=Arrays.copyOf(later,later.length+1);
            appended[later.length]=deadline;
            journal.putLongArray(LATER,appended);
        }
    }

    static boolean settlePenalty(ServerPlayer p,long now) {
        var journal=PlayerWallet.journal(p);
        if (!due(journal.getLong(DEBT),now)) return true;
        var next=journal.copy();
        var later=next.getLongArray(LATER);
        next.remove(DEBT);
        next.remove(LATER);
        if (later.length>0) next.putLong(DEBT,later[0]);
        if (later.length>1) next.putLongArray(LATER,Arrays.copyOfRange(later,1,later.length));
        String loss=Contracts.penalty(next,Shop.Station.HILL,LOSS);
        if (!Contracts.commit(p,next,new InventoryPlan(p.getInventory()),"Бодян узнал о сделке со Спектром"+loss))
            return false;
        p.sendSystemMessage(Component.literal("Бодян: Я знаю, кому ты отдал мой свёрток."+loss));
        return true;
    }

    static void tick(ServerPlayer p,long now) {
        var journal=PlayerWallet.journal(p);
        var run=run(journal,"quiet");
        if (!run.hasUUID(CARGO) || run.getBoolean(DECLINED) || run.getBoolean("called")
                || !live(run,"quiet",now) || run.contains(CALL) && !due(run.getLong(CALL),now)
                || !ContractItems.consumeCargo(p,run,null)) return;
        var next=journal.copy();
        var copy=run(next,"quiet");
        if (!run.contains(CALL)) { // A sealed parcel from an older version.
            copy.putLong(CALL,now+10000+p.getRandom().nextInt(5001));
            Contracts.commit(p,next,new InventoryPlan(p.getInventory()),"");
        } else if (due(run.getLong(CALL),now)) {
            copy.putBoolean("called",true);
            if (Contracts.commit(p,next,new InventoryPlan(p.getInventory()),"Спектр на связи • ПКМ со свёртком в руке")) {
                FieldWork.sound(p,Utopia.NOTICE);
                p.sendSystemMessage(Component.literal("Спектр: Слышишь меня? За свёрток дам $35. Договоримся?\nПКМ со свёртком в руке — ответить."));
            }
        }
    }

    static void lost(CompoundTag run) {
        run.remove(CALL);
        run.remove("called");
    }

    private static boolean holding(ServerPlayer p,CompoundTag run,long now) {
        var stack=p.getMainHandItem();
        return p.containerMenu==p.inventoryMenu && p.inventoryMenu.getCarried().isEmpty()
                && live(run,"quiet",now) && run.hasUUID(CARGO) && stack.is(QuestItem.STASH_PACKAGE.item())
                && ContractItems.matches(stack,run);
    }

    static boolean radio(ServerPlayer p) {
        var run=run(PlayerWallet.journal(p),"quiet");
        if (!holding(p,run,System.currentTimeMillis())) return false;
        if (!run.getBoolean("called")) { hint(p,"Запечатано • отнесите Бодяну"); return true; }
        ShopNetwork.sendStory(p,new Conversation.Page(run.getUUID(CARGO),1,"Спектр","Закрытая частота • Тишина",
                "Будем считать, что ты ничего там не нашёл. Передай свёрток мне за $35, и я запомню услугу. Только не вскрывай.",
                List.of(new Conversation.Answer("Отдать Спектру • $35 и +10 реп.", "",false),
                        new Conversation.Answer("Отказать • отнести Бодяну","",false),
                        new Conversation.Answer("Вскрыть и оставить себе • без оплаты","",false)),true,Conversation.View.RADIO));
        return true;
    }

    static void answer(ServerPlayer p,Conversation.Selection selection) {
        long now=System.currentTimeMillis();
        var next=TransactionService.journal(p);
        var run=run(next,"quiet");
        if (selection.revision()!=1 || !holding(p,run,now) || !run.getBoolean("called")
                || !due(run.getLong(CALL),now) || !selection.session().equals(run.getUUID(CARGO))) return;
        var plan=new InventoryPlan(p.getInventory());
        if (selection.answer()==1) {
            run.putBoolean(DECLINED,true);
            lost(run);
            Contracts.commit(p,next,plan,"Вы отказали Спектру • отнесите свёрток Бодяну");
            return;
        }
        if (!ContractItems.consumeCargo(p,run,plan)) return;
        long balance=PlayerWallet.balance(p);
        String notice;
        if (selection.answer()==0) {
            if (balance>Long.MAX_VALUE-100L*SALE) { hint(p,"Достигнут предел баланса"); return; }
            balance+=100L*SALE;
            TransactionService.reputation(next,"MARKET",TRUST);
            schedulePenalty(next,now+DELAY);
            notice="Сделка со Спектром • $35 • +10 реп.";
        } else if (selection.answer()==2) {
            var photo=new ItemStack(QuestItem.OLD_PHOTO.item());
            photo.getOrCreateTag().putBoolean("MotherPhoto",true);
            photo.setHoverName(Component.literal(DocumentItem.MOTHER.title()));
            if (!plan.add(photo) || !plan.add(new ItemStack(QuestItem.CIRCUIT_BOARD.item()))) {
                hint(p,"Нужен ещё один свободный слот • ПКМ по свёртку для повтора");
                return;
            }
            notice="Компромат на Спектра • Фотография мамы (ПКМ) и электронная плата";
        } else return;
        var outcome=selection.answer()==0?ContractOutcome.BETRAYAL:ContractOutcome.ALTERNATIVE;
        next.putString("quietOutcome",selection.answer()==0?"Спектр • $35 • +10 реп.":"Свёрток вскрыт • без оплаты");
        TransactionService.finish(p,next,plan,balance,"quiet",outcome,now,notice);
    }
}
