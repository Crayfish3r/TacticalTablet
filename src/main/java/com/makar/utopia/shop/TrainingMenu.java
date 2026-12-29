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
    private record Drink(String name,Item item,long cents) {}

    private final ServerPlayer owner;
    private final ShopTrader trainer;
    private final UUID session;
    private final int entityId;
    private int revision;
    private int lastTick=-1;
    private TrainingSnapshot snapshot;
    private int supported;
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
        if (player.containerMenu instanceof TrainingMenu opened && session.equals(opened.session)) {
            opened.start(GREETINGS.get(player.getRandom().nextInt(GREETINGS.size())));
            if (opened.supported!=0 && StoryRework.phase(PlayerWallet.journal(player))==com.makar.utopia.tutorial.StoryRules.Phase.TRAIN) TutorialService.observed(player,com.makar.utopia.tutorial.TutorialRules.Step.EDIK);
        }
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

    public TrainingSnapshot snapshot() { return snapshot; }

    public void accept(TrainingSnapshot incoming) {
        if (owner == null && session.equals(incoming.session())
                && (snapshot == null || incoming.revision() > snapshot.revision())) snapshot = incoming;
    }

    private static List<Drink> drinks() {
        return List.of(new Drink("Энергетик",Supplies.ENERGY_DRINK.get(),PriceGuard.trainer("energy_drink",SupplyPrices.trainerBid("energy_drink"))),
                new Drink("Monster Original",Supplies.MONSTER_ORIGINAL.get(),PriceGuard.trainer("monster_original",SupplyPrices.trainerBid("monster_original"))),
                new Drink("Monster White",Supplies.MONSTER_WHITE.get(),PriceGuard.trainer("monster_white",SupplyPrices.trainerBid("monster_white"))),
                new Drink("Monster VR45",Supplies.MONSTER_VR45.get(),PriceGuard.trainer("monster_vr45",SupplyPrices.trainerBid("monster_vr45"))),
                new Drink("Жетон бандита",Utopia.LOOTER_TAG.get(),TrophyPrices.BANDIT),
                new Drink("Жетон охраны Причала",Utopia.PIER_GUARD_TAG.get(),TrophyPrices.PIER),
                new Drink("Жетон охраны Завода",Utopia.FACTORY_GUARD_TAG.get(),TrophyPrices.FACTORY),
                new Drink("Жетон налётчика",Utopia.RAIDER_TAG.get(),TrophyPrices.BANDIT),
                new Drink("Жетон ОПГ Север",Utopia.NORTH_TAG.get(),TrophyPrices.BANDIT));
    }

    private void start(String greeting) {
        for (var skill : TrainingSkill.values()) {
            if (ParCoolCompat.available(owner, skill)) supported |= 1 << skill.ordinal();
        }
        boolean storyTraining=StoryRework.phase(PlayerWallet.journal(owner))==com.makar.utopia.tutorial.StoryRules.Phase.TRAIN;
        StoryRework.alreadyTrained(owner,supported);
        if (StoryRework.phase(PlayerWallet.journal(owner))==com.makar.utopia.tutorial.StoryRules.Phase.TRAIN)
            reply(supported==0?"Приёмы ParCool недоступны. Повтори разговор после проверки сохранения.":"Спектр дал тебе жетон? Выбери доступный приём в дереве. Один новый приём стоит один жетон.");
        else reply(storyTraining?"Новых доступных приёмов сейчас нет. Продолжай путь — скоро Спектр свяжется по рации.":greeting);
    }

    private TrainingSnapshot capture(int version, String speech) {
        var journal = PlayerWallet.journal(owner);
        int learned = 0;
        for (var skill : TrainingSkill.values()) {
            if (TrainingProgress.learned(journal, skill)) learned |= 1 << skill.ordinal();
        }
        var stock = new ArrayList<TrainingSnapshot.Drink>();
        for (var drink : drinks()) stock.add(new TrainingSnapshot.Drink(drink.name, drink.cents, countSale(drink.item)));
        int tokens=count(Utopia.TRAINER_TOKEN.get());
        return new TrainingSnapshot(session, version, learned, supported, tokens,
                PlayerWallet.balance(owner), count(QuestItem.ELECTRIC_FUSE.item()),
                count(QuestItem.INDUSTRIAL_BATTERY.item()), stock, speech,canRecover(journal,tokens));
    }

    private void reply(String speech) {
        snapshot = capture(++revision, speech);
        ShopNetwork.send(owner, snapshot);
    }

    @Override public void broadcastChanges() {
        super.broadcastChanges();
        if (owner == null || snapshot == null || owner.tickCount % 10 != 0 || !stillValid(owner)) return;
        if (!snapshot.equals(capture(revision, snapshot.quote()))) reply(snapshot.quote());
    }

    void choose(ServerPlayer player, Conversation.Selection request) {
        if (owner != player || player.containerMenu != this || !stillValid(player) || request.menu() != containerId
                || !session.equals(request.session()) || snapshot == null || lastTick == player.tickCount) return;
        lastTick = player.tickCount;
        if (request.revision() != revision) {
            ShopNetwork.send(player, snapshot);
            return;
        }
        int action = request.answer();
        if (action >= 0 && action < TrainingSkill.values().length) {
            learn(TrainingSkill.values()[action]);
        } else if (action == TrainingSnapshot.FUSES) {
            exchange(QuestItem.ELECTRIC_FUSE.item(), 2);
        } else if (action == TrainingSnapshot.BATTERY) {
            exchange(QuestItem.INDUSTRIAL_BATTERY.item(), 1);
        } else if (action == TrainingSnapshot.RECOVER) {
            recoverToken();
        } else if (action >= TrainingSnapshot.SELL && action < TrainingSnapshot.SELL + TrainingSnapshot.DRINK_COUNT) {
            sell(drinks().get(action - TrainingSnapshot.SELL));
        }
    }

    private boolean canRecover(net.minecraft.nbt.CompoundTag journal,int tokens) {
        return StoryRework.phase(journal)==com.makar.utopia.tutorial.StoryRules.Phase.TRAIN
                && tokens==0 && !StoryRework.validTrainingToken(journal,getCarried());
    }
    private void recoverToken() {
        var journal=PlayerWallet.journal(owner).copy();
        if (!getCarried().isEmpty() || !canRecover(journal,count(Utopia.TRAINER_TOKEN.get()))) { reply("Жетон уже есть или обучение завершено."); return; }
        var plan=new InventoryPlan(owner.getInventory());
        if (!StoryRework.issueTrainingToken(journal,plan)) { reply("Освободи место для жетона."); return; }
        if (!PlayerWallet.commit(owner,plan.changes(),PlayerWallet.balance(owner),journal)) { reply("Не удалось вернуть жетон."); return; }
        owner.inventoryMenu.broadcastChanges(); reply("Учебный жетон возвращён. Выбери приём.");
    }
    private void learn(TrainingSkill skill) {
        var journal=PlayerWallet.journal(owner).copy();
        var token=Utopia.TRAINER_TOKEN.get();
        if (!ParCoolCompat.available(owner,skill)
                || !skill.canLearn(candidate->TrainingProgress.learned(journal,candidate),count(token))) {
            reply("Условия обучения изменились.");
            return;
        }
        var plan=new InventoryPlan(owner.getInventory());
        if (!remove(plan,token,1)) { reply("Нужен жетон тренера."); return; }
        TrainingProgress.record(journal,skill);
        boolean storyTrained=StoryRework.trained(journal);
        boolean learnedTutorial=TutorialService.available(owner) && (
                TutorialService.observeServer(journal,com.makar.utopia.tutorial.TutorialRules.Step.TOKEN)
                | TutorialService.observeServer(journal,com.makar.utopia.tutorial.TutorialRules.Step.SKILL));
        if (!PlayerWallet.commit(owner,plan.changes(),PlayerWallet.balance(owner),journal)) {
            reply("Не удалось сохранить обучение.");
            return;
        }
        boolean applied=TrainingProgress.apply(owner);
        if (storyTrained) Contracts.sync(owner,"Тренировка завершена • Ожидай связь по рации");
        if (learnedTutorial) TutorialService.sync(owner);
        owner.inventoryMenu.broadcastChanges();
        trainer.dealSound();
        reply(applied?"Вот это дело! Приём изучен.":"Приём сохранён. Перезайди, чтобы повторить синхронизацию с ParCool.");
    }

    private int countSale(Item item) {
        int count=0;
        for (int slot=0;slot<Inventory.INVENTORY_SIZE;slot++) {
            var stack=owner.getInventory().getItem(slot);
            if (stack.is(item) && !Supplies.starter(stack) && !UsedItems.bound(stack) && !StoryRework.bound(stack) && !HillContracts.bound(stack)) count+=stack.getCount();
        }
        return count;
    }

    private boolean removeSale(InventoryPlan plan,Item item) {
        for (int slot=0;slot<Inventory.INVENTORY_SIZE;slot++) {
            var stack=owner.getInventory().getItem(slot);
            if (!stack.is(item) || Supplies.starter(stack) || UsedItems.bound(stack) || StoryRework.bound(stack) || HillContracts.bound(stack)) continue;
            plan.set(slot,stack.copyWithCount(stack.getCount()-1));
            return true;
        }
        return false;
    }

    private void sell(Drink drink) {
        if (drink.cents<=0) { reply("Сейчас этот товар не выкупаю."); return; }
        var plan=new InventoryPlan(owner.getInventory());
        long balance=PlayerWallet.balance(owner);
        if (!removeSale(plan,drink.item)) { reply("Этого предмета больше нет в сумке."); return; }
        if (Long.MAX_VALUE-balance<drink.cents) { reply("Кошелёк переполнен."); return; }
        String source=TrophyPrices.IDS.contains(net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(drink.item).getPath())
                ?"trophy":"trainer";
        if (!Market.commitRedemption(owner,plan.changes(),balance+drink.cents,source).ok()) {
            reply("Не удалось сохранить сделку.");
            return;
        }
        owner.inventoryMenu.broadcastChanges();
        trainer.dealSound();
        reply("Беру! "+Shop.dollars(drink.cents)+" за штуку.");
    }

    private void exchange(Item item,int amount) {
        var plan=new InventoryPlan(owner.getInventory());
        if (!remove(plan,item,amount)) { reply("Не хватает деталей."); return; }
        if (!plan.add(new ItemStack(Utopia.TRAINER_TOKEN.get()))) { reply("Освободи место под жетон."); return; }
        net.minecraft.nbt.CompoundTag journal=null;
        if (TutorialService.needs(owner,com.makar.utopia.tutorial.TutorialRules.Step.TOKEN)) {
            journal=PlayerWallet.journal(owner).copy();
            TutorialService.observeServer(journal,com.makar.utopia.tutorial.TutorialRules.Step.TOKEN);
        }
        if (!PlayerWallet.commit(owner,plan.changes(),PlayerWallet.balance(owner),journal)) {
            reply("Не удалось сохранить обмен.");
            return;
        }
        if (journal!=null) TutorialService.sync(owner);
        owner.inventoryMenu.broadcastChanges();
        trainer.dealSound();
        reply("Отлично, держи жетон.");
    }

    private int count(Item item) {
        int count=0; boolean token=item==Utopia.TRAINER_TOKEN.get();
        var journal=token?PlayerWallet.journal(owner):null;
        int slots=token?owner.getInventory().getContainerSize():Inventory.INVENTORY_SIZE;
        for (int slot=0;slot<slots;slot++) {
            var stack=owner.getInventory().getItem(slot);
            if (stack.is(item) && (!token || StoryRework.validTrainingToken(journal,stack))) count+=stack.getCount();
        }
        return count;
    }

    private boolean remove(InventoryPlan plan,Item item,int amount) {
        boolean token=item==Utopia.TRAINER_TOKEN.get(); var journal=token?PlayerWallet.journal(owner):null;
        int slots=token?owner.getInventory().getContainerSize():Inventory.INVENTORY_SIZE;
        for (int slot=0;slot<slots && amount>0;slot++) {
            var stack=owner.getInventory().getItem(slot);
            if (!stack.is(item) || token && !StoryRework.validTrainingToken(journal,stack)) continue;
            int removed=Math.min(stack.getCount(),amount);
            plan.set(slot,stack.copyWithCount(stack.getCount()-removed));
            amount-=removed;
        }
        return amount==0;
    }
}
