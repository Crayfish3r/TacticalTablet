package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.inventory.InventoryPlan;
import com.makar.utopia.survival.Supplies;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.UUID;
import java.util.stream.LongStream;

import static com.makar.utopia.shop.BodyanRules.*;

final class BodyanJobs {
    private static final String CALL="quietCall", DEBT="quietBetrayal", DECLINED="quietDeclined";
    private static final String CARGO=Contracts.CARGO;
    private BodyanJobs() {}

    private static CompoundTag run(CompoundTag journal,String id) {
        return journal.getCompound("active").getCompound(id);
    }

    private static boolean live(CompoundTag run,String id,long now) {
        return !run.isEmpty() && !Contracts.expired(Contracts.book.find(id),run,now);
    }

    static boolean use(ServerPlayer p,BlockPos pos) {
        if (!pos.closerToCenterThan(p.position(),6)) return false;
        int x=pos.getX(), z=pos.getZ();
        var state=p.serverLevel().getBlockState(pos);
        boolean stocks=state.is(Utopia.PINE.get()) && port(x,z);
        if (!stocks && !(state.is(Blocks.BARREL) && QUIET_AREA.contains(x,z))) return false;
        String id=stocks?"stocks":"quiet";
        long now=System.currentTimeMillis();
        var journal=PlayerWallet.journal(p).copy();
        var run=run(journal,id);
        if (!live(run,id,now)) return false;
        if (stocks) count(p,pos,journal,run);
        else search(p,pos,journal,run,now);
        return true;
    }

    private static void hint(ServerPlayer p,String text) {
        p.displayClientMessage(Component.literal(text),true);
    }

    // Freeze the batch at first inspection. Chunk palettes skip sections without pine crates.
    private static long[] batch(ServerPlayer p) {
        var positions=LongStream.builder();
        for (int cx=MIN_X>>4;cx<=MAX_X>>4;cx++) for (int cz=MIN_Z>>4;cz<=MAX_Z>>4;cz++) {
            var chunk=p.serverLevel().getChunk(cx,cz);
            chunk.findBlocks(state->state.is(Utopia.PINE.get()),(pos,state)->{
                if (port(pos.getX(),pos.getZ())) positions.add(pos.asLong());
            });
        }
        return positions.build().sorted().toArray();
    }

    private static void count(ServerPlayer p,BlockPos pos,CompoundTag journal,CompoundTag run) {
        if (!run.contains("batch")) {
            if (run.getInt("step")>0) { hint(p,"Прежний заказ выполнен • вернитесь к Бодяну"); return; }
            if (run.contains("count")) run.putInt("openedBefore051",run.getInt("count"));
            run.putLongArray("batch",batch(p));
        }
        int index=Arrays.binarySearch(run.getLongArray("batch"),pos.asLong());
        if (index<0) { hint(p,"Этот ящик не из партии Бодяна"); return; }
        var seen=BitSet.valueOf(run.getLongArray("seen"));
        if (seen.get(index)) { hint(p,"Уже учтён • всего посчитано "+seen.cardinality()); return; }
        seen.set(index);
        run.putLongArray("seen",seen.toLongArray());
        run.putInt("step",1);
        run.putInt("count",seen.cardinality());
        Contracts.commit(p,journal,new InventoryPlan(p.getInventory()),"Складские остатки • посчитано "+seen.cardinality());
    }

    static Report result(CompoundTag run) {
        return report(run.getInt("count"),run.getLongArray("batch").length);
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
        long period=ContractBook.rotationAt(run.getLong("until")-35*ContractBook.MINUTE);
        int mask=journal.getLong("quietPeriod")==period?journal.getInt("quietLoot"):0;
        boolean loot=(mask & (1<<index))==0;
        if (!found && !loot) { hint(p,"Здесь уже пусто"); return; }
        var plan=new InventoryPlan(p.getInventory());
        String notice="";
        if (found) {
            var cargo=QuestItem.cargo("quiet");
            var token=UUID.randomUUID();
            cargo.getOrCreateTag().putUUID(CARGO,token);
            if (!plan.add(cargo)) { hint(p,"Освободите место для тайника"); return; }
            run.putUUID(CARGO,token);
            run.putInt("step",1);
            if (!run.getBoolean(DECLINED)) run.putLong(CALL,now+10000+p.getRandom().nextInt(5001));
            notice="Тайник найден • можно сдать Бодяну или продолжить поиск";
        }
        if (loot) {
            var parcel=plan.changes();
            var item=trinket(p);
            Contracts.markFound(item);
            if (plan.add(item)) {
                journal.putLong("quietPeriod",period);
                journal.putInt("quietLoot",mask | (1<<index));
                notice+=(found?" • ":"В бочке • ")+item.getHoverName().getString()+" ×"+item.getCount();
            } else if (found) {
                // InventoryPlan.add may have staged part of a stack. Keep only the parcel.
                plan=new InventoryPlan(p.getInventory());
                parcel.forEach(plan::set);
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

    static void tick(ServerPlayer p,long now) {
        var journal=PlayerWallet.journal(p);
        if (due(journal.getLong(DEBT),now)) {
            var next=journal.copy();
            next.remove(DEBT);
            String loss=Contracts.penalty(next,Shop.Station.HILL,LOSS);
            if (Contracts.commit(p,next,new InventoryPlan(p.getInventory()),"Бодян узнал о сделке со Спектром"+loss))
                p.sendSystemMessage(Component.literal("Бодян: Я знаю, кому ты отдал мой свёрток."+loss));
            return;
        }
        var run=run(journal,"quiet");
        if (!run.hasUUID(CARGO) || run.getBoolean(DECLINED) || run.getBoolean("called")
                || !live(run,"quiet",now) || run.contains(CALL) && !due(run.getLong(CALL),now)
                || !Contracts.consumeCargo(p,run,null)) return;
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
                && stack.hasTag() && stack.getTag().hasUUID(CARGO)
                && run.getUUID(CARGO).equals(stack.getTag().getUUID(CARGO));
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
        var next=PlayerWallet.journal(p).copy();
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
        if (!Contracts.consumeCargo(p,run,plan)) return;
        long balance=PlayerWallet.balance(p);
        String notice;
        if (selection.answer()==0) {
            if (balance>Long.MAX_VALUE-100L*SALE) { hint(p,"Достигнут предел баланса"); return; }
            balance+=100L*SALE;
            next.putInt("rep_MARKET",DeliveryRules.reputation(next.getInt("rep_MARKET"),TRUST));
            next.putLong(DEBT,now+DELAY);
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
        Contracts.recordCompletion(next,"quiet",run,now);
        Contracts.remove(next,"quiet");
        next.putString("quietOutcome",selection.answer()==0?"Спектр • $35 • +10 реп.":"Свёрток вскрыт • без оплаты");
        Contracts.save(p,next,plan,balance,notice);
    }
}
