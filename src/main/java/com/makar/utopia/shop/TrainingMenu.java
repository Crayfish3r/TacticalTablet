package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.compat.ParCoolCompat;
import com.makar.utopia.inventory.InventoryPlan;
import com.makar.utopia.survival.Supplies;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.network.NetworkHooks;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class TrainingMenu extends AbstractContainerMenu {
    private static final List<String> GREETINGS=List.of(
            "Здарова чел, ну ты это... Проходи в мой дворец спорта!",
            "Ну как там успехи, не устал еще?",
            "Давай потреним, а то я забуду как ходить, хы-хы",
            "Это кто сюда прибежал? А, это ты! Добро пожаловать!"
    );
    private record Choice(String label,String lock,Runnable next) {
        Choice(String label,Runnable next) { this(label,"",next); }
    }
    private record Drink(String name,Item item,long cents) {}

    private final ServerPlayer owner;
    private final ShopTrader trainer;
    private final UUID session;
    private final int entityId;
    private int revision;
    private int lastTick=-1;
    private List<Choice> choices=List.of();
    private Conversation.Page page;

    public TrainingMenu(int id,Inventory inventory,FriendlyByteBuf buffer) {
        this(id,inventory,null,buffer.readUUID(),buffer.readVarInt());
    }

    private TrainingMenu(int id,Inventory inventory,ShopTrader trainer,UUID session,int entityId) {
        super(Shop.TRAINING_MENU.get(),id);
        this.owner=trainer!=null && inventory.player instanceof ServerPlayer player?player:null;
        this.trainer=trainer;
        this.session=session;
        this.entityId=entityId;
    }

    static void open(ServerPlayer player,ShopTrader trainer) {
        if (player.containerMenu instanceof TrainingMenu current && current.trainer==trainer) return;
        UUID session=UUID.randomUUID();
        NetworkHooks.openScreen(player,new SimpleMenuProvider(
                (id,inventory,ignored)->new TrainingMenu(id,inventory,trainer,session,trainer.getId()),Component.literal("Эдик")),
                buffer->buffer.writeUUID(session).writeVarInt(trainer.getId()));
        if (player.containerMenu instanceof TrainingMenu opened && session.equals(opened.session))
            opened.home(GREETINGS.get(player.getRandom().nextInt(GREETINGS.size())));
    }

    public int entityId() { return entityId; }
    public UUID session() { return session; }
    public Conversation.Page page() { return page; }

    public void accept(Conversation.Page incoming) {
        if (owner==null && session.equals(incoming.session()) && (page==null || incoming.revision()>page.revision()))
            page=incoming;
    }

    @Override public ItemStack quickMoveStack(Player player,int slot) { return ItemStack.EMPTY; }
    @Override public boolean stillValid(Player player) {
        return owner==null || owner==player && trainer.shop()==Shop.Station.EDIK && trainer.allows(owner);
    }

    void choose(ServerPlayer player,Conversation.Selection request) {
        if (owner!=player || player.containerMenu!=this || !stillValid(player) || request.menu()!=containerId
                || !session.equals(request.session()) || request.revision()!=revision || lastTick==player.tickCount
                || request.answer()<0 || request.answer()>=choices.size()) return;
        var choice=choices.get(request.answer());
        if (!choice.lock.isEmpty()) return;
        lastTick=player.tickCount;
        choice.next.run();
    }

    private void show(String speech,Choice... options) { show(speech,List.of(options)); }

    private void show(String speech,List<Choice> options) {
        choices=List.copyOf(options);
        String status="Жетоны тренера • "+count(Utopia.TRAINER_TOKEN.get())+"     Кошелёк • "+Shop.dollars(PlayerWallet.balance(owner));
        var answers=choices.stream().map(choice->new Conversation.Answer(choice.label,choice.lock,false)).toList();
        ShopNetwork.sendStory(owner,new Conversation.Page(session,++revision,"Эдик","Тренер • Лагерь",
                speech+"\n\n"+status,answers,true,Conversation.View.STAY));
    }

    private void home() { home("Ну, что сегодня тренируем?"); }
    private void home(String greeting) {
        show(greeting,new Choice("Бег и прыжки",()->skill(TrainingSkill.FAST_RUN,"")),
                new Choice("Хват и лазание",()->skill(TrainingSkill.HANG_ON,"")),
                new Choice("Ползание",()->skill(TrainingSkill.CRAWL,"")),
                new Choice("Сдать энергетики",()->drinks("")),
                new Choice("Обменять детали на жетон",()->exchange("")));
    }

    private void skill(TrainingSkill skill,String notice) {
        var journal=PlayerWallet.journal(owner);
        boolean learned=TrainingProgress.learned(journal,skill);
        boolean available=ParCoolCompat.available(owner,skill);
        var options=new ArrayList<Choice>();
        if (!learned) {
            String lock=!available?"Нет ParCool 4.0.2.0":
                    !TrainingProgress.learned(journal,skill.parent)?"Нужен предыдущий навык":
                            count(Utopia.TRAINER_TOKEN.get())==0?"Нужен жетон":"";
            options.add(new Choice("Выучить за 1 жетон",lock,()->learn(skill)));
        }
        if (!skill.children().isEmpty()) options.add(new Choice("Следующие навыки",()->children(skill,0)));
        options.add(new Choice("Назад",skill.parent==null?this::home:()->children(skill.parent,0)));
        String prerequisite=skill.parent==null?"Базовый навык":"Требуется • "+skill.parent.title;
        String status=learned?"Изучено":prerequisite;
        if (!available) status+=" • ParCool недоступен";
        show((notice.isEmpty()?"":notice+"\n\n")+skill.title+" • "+status+"\n\n"
                +skill.description+"\n\nУправление • "+skill.controls,options);
    }

    private void children(TrainingSkill skill,int offset) {
        var list=skill.children();
        var options=new ArrayList<Choice>();
        for (var child:list.subList(offset,Math.min(offset+3,list.size()))) {
            String label=child.title;
            if (TrainingProgress.learned(PlayerWallet.journal(owner),child)) label="✓ "+label;
            options.add(new Choice(label,()->skill(child,"")));
        }
        if (list.size()>3) options.add(new Choice(offset==0?"Ещё навыки":"Первая страница",
                ()->children(skill,offset==0?3:0)));
        options.add(new Choice("Назад",()->skill(skill,"")));
        show("Продолжение навыка «"+skill.title+"». Выбери приём, чтобы посмотреть описание и управление.",options);
    }

    private void learn(TrainingSkill skill) {
        var journal=PlayerWallet.journal(owner).copy();
        var token=Utopia.TRAINER_TOKEN.get();
        if (!ParCoolCompat.available(owner,skill)
                || !skill.canLearn(candidate->TrainingProgress.learned(journal,candidate),count(token))) {
            skill(skill,"Условия обучения изменились.");
            return;
        }
        var plan=new InventoryPlan(owner.getInventory());
        if (!remove(plan,token,1)) { skill(skill,"Нужен жетон тренера."); return; }
        TrainingProgress.record(journal,skill);
        if (!PlayerWallet.commit(owner,plan.changes(),PlayerWallet.balance(owner),journal)) {
            skill(skill,"Не удалось сохранить обучение.");
            return;
        }
        boolean applied=TrainingProgress.apply(owner);
        owner.inventoryMenu.broadcastChanges();
        trainer.dealSound();
        skill(skill,applied?"Вот это дело! Приём изучен.":"Приём сохранён. Перезайди, чтобы повторить синхронизацию с ParCool.");
    }

    private void drinks(String notice) {
        var drinks=List.of(new Drink("Энергетик",Supplies.ENERGY_DRINK.get(),SupplyPrices.trainerBid("energy_drink")),
                new Drink("Monster Original",Supplies.MONSTER_ORIGINAL.get(),SupplyPrices.trainerBid("monster_original")),
                new Drink("Monster White",Supplies.MONSTER_WHITE.get(),SupplyPrices.trainerBid("monster_white")),
                new Drink("Monster VR45",Supplies.MONSTER_VR45.get(),SupplyPrices.trainerBid("monster_vr45")));
        var options=new ArrayList<Choice>();
        for (var drink:drinks) options.add(new Choice(drink.name+" • "+Shop.dollars(drink.cents),
                count(drink.item)==0?"Нет в сумке":"",()->sell(drink)));
        options.add(new Choice("Назад",this::home));
        show((notice.isEmpty()?"":notice+"\n\n")+"Энергетики беру поштучно. Чем реже банка, тем больше плачу.",options);
    }

    private void sell(Drink drink) {
        var plan=new InventoryPlan(owner.getInventory());
        long balance=PlayerWallet.balance(owner);
        if (!remove(plan,drink.item,1)) { drinks("Этой банки больше нет в сумке."); return; }
        if (Long.MAX_VALUE-balance<drink.cents) { drinks("Кошелёк переполнен."); return; }
        if (!PlayerWallet.commit(owner,plan.changes(),balance+drink.cents)) {
            drinks("Не удалось сохранить сделку.");
            return;
        }
        owner.inventoryMenu.broadcastChanges();
        trainer.dealSound();
        drinks("Беру! "+Shop.dollars(drink.cents)+" за банку.");
    }

    private void exchange(String notice) {
        show((notice.isEmpty()?"":notice+"\n\n")+"Для полосы нужны детали. За два предохранителя или один аккумулятор дам жетон.",
                new Choice("Сдать 2 предохранителя",count(QuestItem.ELECTRIC_FUSE.item())<2?"Не хватает деталей":"",
                        ()->exchange(QuestItem.ELECTRIC_FUSE.item(),2)),
                new Choice("Сдать 1 аккумулятор",count(QuestItem.INDUSTRIAL_BATTERY.item())<1?"Не хватает деталей":"",
                        ()->exchange(QuestItem.INDUSTRIAL_BATTERY.item(),1)),
                new Choice("Назад",this::home));
    }

    private void exchange(Item item,int amount) {
        var plan=new InventoryPlan(owner.getInventory());
        if (!remove(plan,item,amount)) { exchange("Не хватает деталей."); return; }
        if (!plan.add(new ItemStack(Utopia.TRAINER_TOKEN.get()))) { exchange("Освободи место под жетон."); return; }
        if (!PlayerWallet.commit(owner,plan.changes(),PlayerWallet.balance(owner))) {
            exchange("Не удалось сохранить обмен.");
            return;
        }
        owner.inventoryMenu.broadcastChanges();
        trainer.dealSound();
        exchange("Отлично, держи жетон.");
    }

    private int count(Item item) {
        int count=0;
        for (int slot=0;slot<Inventory.INVENTORY_SIZE;slot++) {
            var stack=owner.getInventory().getItem(slot);
            if (stack.is(item)) count+=stack.getCount();
        }
        return count;
    }

    private boolean remove(InventoryPlan plan,Item item,int amount) {
        for (int slot=0;slot<Inventory.INVENTORY_SIZE && amount>0;slot++) {
            var stack=owner.getInventory().getItem(slot);
            if (!stack.is(item)) continue;
            int removed=Math.min(stack.getCount(),amount);
            plan.set(slot,stack.copyWithCount(stack.getCount()-removed));
            amount-=removed;
        }
        return amount==0;
    }
}
