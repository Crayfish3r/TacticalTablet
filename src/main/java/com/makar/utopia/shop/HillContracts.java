package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.boundary.PatrolBandits;
import com.makar.utopia.inventory.InventoryPlan;
import com.makar.utopia.shop.ContractBook.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/** HILL 01. Durable progress belongs to the existing contract attempt; the world is a projection. */
public final class HillContracts {
    static final String VERSION="hillRework01", SELECTED="hillSites", SEEN="hillSeen", SUSPECT="hillSuspect";
    static final String ITEM="UtopiaHillCargo", REPORT="hillReportVerified";
    private static final String RARE="hillRare", RAID_PERIOD="hillRaidPeriod", RAID_MASK="hillRaidMask";
    private static final Set<String> IDS=Set.of("first","snacks","tools","patrol");
    private static final List<QuestItem> RARES=List.of(QuestItem.GOLD_WATCH,QuestItem.GOLD_RING,
            QuestItem.ANTIQUE_COMPASS,QuestItem.FREE_CITY_MEDAL);
    private static final Map<UUID,Search> searches=new HashMap<>();
    private record Search(String id,UUID attempt,ServerLevel level,BlockPos pos,int site,int start,int duration) {}
    private HillContracts() {}

    static boolean supported(Job job) {
        return job!=null && !job.story() && job.trader().equals("HILL")
                && IDS.contains(job.id());
    }
    static boolean available(Job job) {
        return !supported(job) || !job.id().equals("patrol") || PatrolBandits.available();
    }
    static boolean ready(Job job,CompoundTag run) {
        if (!supported(job) || run.getInt("step")!=job.steps().size()) return false;
        return switch(job.id()) {
            case "first","patrol" -> Integer.bitCount(seen(run,job.id()))==3;
            case "snacks","tools" -> run.hasUUID(ContractItems.CARGO)
                    && run.getInt("source")== (job.id().equals("snacks")?0:1);
            default -> false;
        };
    }
    static boolean reworked(CompoundTag run) { return run.getInt(VERSION)==1; }
    static Job definition(Job job) {
        if (!supported(job)) return job;
        String title=job.title(),brief;
        List<Step> steps;
        switch (job.id()) {
            case "first" -> {
                title="Первая вылазка";
                brief="Кто-то обчищает склады в Порту. Осмотри три вскрытых ящика, сопоставь улики и доложи Бодяну.";
                steps=List.of(field(3,"Shift + ПКМ пустой рукой: изучить улики (3 с)"));
            }
            case "snacks" -> {
                title="Вкусняшки";
                brief="Перед отъездом хозяин старого магазина спрятал еду и вещи Бодяна. Найди тайник. Посылку можно вскрыть: −40 реп.";
                steps=List.of(field(1,"Найди магазин и забери продукты и посылку (ПКМ)"));
            }
            case "tools" -> {
                title="Работник месяца";
                brief="В Порту сломался механизм подъёмника. Выясни причину поломки, найди деталь и вернись к Бодяну.";
                steps=List.of(field(1,"ПКМ монтировкой по механизму: диагностика (5 с)"),
                        field(1,"Найди ящик на втором этаже склада (ПКМ)"));
            }
            case "patrol" -> {
                title="Следы разгрузки";
                brief="Бандиты украли часть последнего груза и засели в здании неподалёку от «Тишины». Верни три ящика.";
                steps=List.of(field(3,"ПКМ пустой рукой: забрать три грузовых ящика"));
            }
            default -> { return job; }
        }
        return new Job(job.id(),job.trader(),title,brief,job.chapter(),job.dollars(),job.reputation(),
                job.oneLife(),job.minutes(),job.reward(),job.amount(),steps);
    }
    private static Step field(int count,String text) { return new Step(Kind.FIELD,"*",count,text,null); }
    static int stepCount(Job job,CompoundTag run) {
        return reworked(run) && supported(job)?(job.id().equals("tools")?2:1):job.steps().size();
    }
    static Job effective(Job job,CompoundTag run) { return reworked(run)?definition(job):job; }
    static void start(Job job,CompoundTag run,long now) {
        if (!supported(job)) return;
        run.putInt(VERSION,1);
        var rng=ThreadLocalRandom.current();
        if (job.id().equals("first")) {
            run.putIntArray(SELECTED,HillRules.select(HillRules.FIRST.size(),rng));
            run.putInt(SUSPECT,rng.nextInt(HillRules.SUSPECTS.size()));
        } else if (job.id().equals("patrol")) {
            run.putIntArray(SELECTED,HillRules.select(HillRules.PATROL.size(),rng));
            // Fixed on acceptance; cancellations/reacceptance do not refresh this rotation's NPC loot budget.
            run.putLong(RAID_PERIOD,ContractBook.rotationAt(now));
        } else if (job.id().equals("snacks")) run.putInt(RARE,rng.nextInt(RARES.size()));
    }
    private static CompoundTag run(CompoundTag j,String id) { return j.getCompound("active").getCompound(id); }
    private static boolean live(String id,CompoundTag run,long now) {
        return reworked(run) && run.hasUUID(ContractAttempt.KEY) && supported(Contracts.book.find(id))
                && !Contracts.expired(Contracts.book.find(id),run,now);
    }
    private static List<HillRules.Site> pool(String id) { return id.equals("first")?HillRules.FIRST:HillRules.PATROL; }
    static BlockPos pos(HillRules.Site s) { return new BlockPos(s.x(),s.y(),s.z()); }
    private static int selected(CompoundTag run,String id) {
        return HillRules.selectedMask(run.getIntArray(SELECTED),pool(id).size());
    }
    private static int seen(CompoundTag run,String id) { return run.getInt(SEEN)&selected(run,id); }
    private static boolean remaining(String id,CompoundTag run,int site) {
        return run.getInt("step")==0 && (selected(run,id)&(1<<site))!=0 && (seen(run,id)&(1<<site))==0;
    }
    static Set<BlockPos> required(ServerPlayer p,long now) {
        var result=new HashSet<BlockPos>();
        var journal=PlayerWallet.journal(p);
        for (String id:List.of("first","snacks","tools","patrol")) {
            var run=run(journal,id);
            if (!live(id,run,now)) continue;
            int step=run.getInt("step");
            switch (id) {
                case "first","patrol" -> {
                    var sites=pool(id);
                    for (int i=0;i<sites.size();i++) if (remaining(id,run,i)) result.add(pos(sites.get(i)));
                }
                case "snacks" -> { if (step==0) result.add(pos(HillRules.SNACKS)); }
                case "tools" -> {
                    if (step==0) result.add(pos(HillRules.MECHANISM));
                    else if (step==1) result.add(pos(HillRules.PART));
                }
            }
        }
        return result;
    }
    static Point pin(Job job,CompoundTag run) {
        if (!reworked(run)) return null;
        HillRules.Site site=null;
        switch (job.id()) {
            case "first","patrol" -> {
                int next=HillRules.next(run.getIntArray(SELECTED),seen(run,job.id()),pool(job.id()).size());
                if (next>=0) site=pool(job.id()).get(next);
            }
            case "snacks" -> { if (run.getInt("step")==0) site=HillRules.SNACKS; }
            case "tools" -> site=run.getInt("step")==0?HillRules.MECHANISM:HillRules.PART;
        }
        return site==null?null:new Point(site.mapX(),site.mapZ(),site.radius());
    }
    static String brief(Job job,CompoundTag run) {
        if (job.id().equals("first") && reworked(run)) {
            String clues=HillRules.clues(run.getInt(SUSPECT),Integer.bitCount(seen(run,"first")));
            if (!clues.isEmpty()) return clues;
        }
        if (job.id().equals("snacks") && reworked(run) && run.getInt("step")>0)
            return "Верни посылку и продукты Бодяну. Или вскрой посылку (Shift + ПКМ): один редкий предмет, −40 реп., без выплаты.";
        if (job.id().equals("tools") && reworked(run) && run.getInt("step")==1)
            return "Плата управления сгорела. Запасная лежит в ящике на втором этаже склада.";
        return job.brief();
    }
    static boolean use(ServerPlayer p,BlockPos at) {
        if (!Contracts.eligible(p) || p.containerMenu!=p.inventoryMenu || !p.inventoryMenu.getCarried().isEmpty()
                || !at.closerToCenterThan(p.position(),6) || !HillContractBlocks.owned(p.serverLevel(),at)) return false;
        var journal=PlayerWallet.journal(p);
        long now=System.currentTimeMillis();
        for (String id:List.of("first","patrol")) {
            var run=run(journal,id);
            if (!live(id,run,now)) continue;
            var sites=pool(id);
            for (int i=0;i<sites.size();i++) if (pos(sites.get(i)).equals(at) && remaining(id,run,i)) {
                if (!p.getMainHandItem().isEmpty() || id.equals("first")!=p.isShiftKeyDown()) {
                    hint(p,id.equals("first")?"Shift + ПКМ пустой рукой • обыск":"ПКМ пустой рукой • забрать груз");
                    return true;
                }
                if (id.equals("first")) begin(p,id,run,at,i,60);
                else collect(p,id,run,at,i);
                return true;
            }
        }
        var snacks=run(journal,"snacks");
        if (at.equals(pos(HillRules.SNACKS)) && live("snacks",snacks,now) && snacks.getInt("step")==0) {
            if (p.getMainHandItem().isEmpty() && !p.isShiftKeyDown()) takeCargo(p,"snacks",snacks,at,0);
            else hint(p,"ПКМ пустой рукой • забрать тайник");
            return true;
        }
        var tools=run(journal,"tools");
        if (live("tools",tools,now)) {
            if (at.equals(pos(HillRules.MECHANISM)) && tools.getInt("step")==0) {
                if (p.getMainHandItem().is(Utopia.CROWBAR.get()) && !p.isShiftKeyDown()) begin(p,"tools",tools,at,0,100);
                else hint(p,"ПКМ монтировкой • диагностика");
                return true;
            }
            if (at.equals(pos(HillRules.PART)) && tools.getInt("step")==1) {
                if (p.getMainHandItem().isEmpty() && !p.isShiftKeyDown()) takeCargo(p,"tools",tools,at,1);
                else hint(p,"ПКМ пустой рукой • запасная плата");
                return true;
            }
        }
        return false;
    }
    private static void hint(ServerPlayer p,String msg) { p.displayClientMessage(Component.literal(msg),true); }
    private static void begin(ServerPlayer p,String id,CompoundTag run,BlockPos at,int site,int duration) {
        if (searches.containsKey(p.getUUID())) return;
        searches.put(p.getUUID(),new Search(id,run.getUUID(ContractAttempt.KEY),p.serverLevel(),at,site,p.tickCount,duration));
        hint(p,id.equals("first")?"Обыск… 3 с":"Диагностика… 5 с");
        FieldWork.sound(p,Utopia.BEEP);
    }
    static void leave(ServerPlayer p) { searches.remove(p.getUUID()); }
    static void clear() { searches.clear(); }
    static void tick(ServerPlayer p,long now) {
        var search=searches.get(p.getUUID());
        if (search==null) return;
        var run=run(PlayerWallet.journal(p),search.id());
        boolean first=search.id().equals("first");
        if (!live(search.id(),run,now) || !ContractAttempt.matches(run,search.attempt()) || p.serverLevel()!=search.level()
                || !search.pos().closerToCenterThan(p.position(),6) || !HillContractBlocks.owned(search.level(),search.pos())
                || p.containerMenu!=p.inventoryMenu || !p.inventoryMenu.getCarried().isEmpty()
                || (first?!p.isShiftKeyDown() || !p.getMainHandItem().isEmpty() || !remaining("first",run,search.site())
                         :p.isShiftKeyDown() || !p.getMainHandItem().is(Utopia.CROWBAR.get()) || run.getInt("step")!=0)) {
            leave(p); hint(p,"Действие прервано"); return;
        }
        int left=search.duration()-(p.tickCount-search.start());
        if (left>0) { hint(p,(first?"Обыск… ":"Диагностика… ")+((left+19)/20)+" с"); return; }
        leave(p);
        if (first) collect(p,"first",run,search.pos(),search.site());
        else {
            var next=TransactionService.journal(p);
            run(next,"tools").putInt("step",1);
            if (Contracts.commit(p,next,new InventoryPlan(p.getInventory()),"Сгорела плата управления. Запасная — в ящике на втором этаже склада."))
                HillContractBlocks.reconcile(p.serverLevel());
        }
    }
    private static void collect(ServerPlayer p,String id,CompoundTag live,BlockPos at,int site) {
        if (!remaining(id,live,site) || !HillContractBlocks.owned(p.serverLevel(),at)) return;
        var journal=TransactionService.journal(p);
        var run=run(journal,id);
        if (!ContractAttempt.matches(run,live.getUUID(ContractAttempt.KEY))) return;
        int mask=seen(run,id)|(1<<site),count=Integer.bitCount(mask);
        run.putInt(SEEN,mask);
        if (count==3) { run.putInt("step",1); run.remove("count"); }
        else run.putInt("count",count);
        String notice=id.equals("first")?"Улики изучены • "+count+"/3":"Груз собран • "+count+"/3";
        if (count==3) notice+=" • возвращайтесь к Бодяну";
        if (Contracts.commit(p,journal,new InventoryPlan(p.getInventory()),notice)) {
            if (id.equals("first")) {
                int suspect=run.getInt(SUSPECT);
                if (suspect>=0 && suspect<HillRules.CLUES.size())
                    p.sendSystemMessage(Component.literal(HillRules.CLUES.get(suspect).get(count-1)));
                hint(p,"Улики изучены.");
            }
            HillContractBlocks.reconcile(p.serverLevel());
        }
    }
    private static ItemStack food() {
        var item=ForgeRegistries.ITEMS.getValue(ResourceLocation.tryParse("utopia:hardtack"));
        return item==null || item==net.minecraft.world.item.Items.AIR?ItemStack.EMPTY:new ItemStack(item,4);
    }
    private static void takeCargo(ServerPlayer p,String id,CompoundTag live,BlockPos at,int step) {
        if (!HillContractBlocks.owned(p.serverLevel(),at)) return;
        var next=TransactionService.journal(p); var run=run(next,id);
        if (!ContractAttempt.matches(run,live.getUUID(ContractAttempt.KEY)) || run.getInt("step")!=step || run.hasUUID(ContractItems.CARGO)) return;
        var plan=new InventoryPlan(p.getInventory());
        boolean snacks=id.equals("snacks");
        var cargo=new ItemStack((snacks?QuestItem.BODYAN_PARCEL:QuestItem.CIRCUIT_BOARD).item());
        cargo.getOrCreateTag().putString(ITEM,id);
        if (!ContractItems.issue(plan,run,cargo)) { hint(p,"Освободите место для груза"); return; }
        if (snacks) {
            var food=food();
            if (food.isEmpty()) { hint(p,"Предмет продуктов недоступен"); return; }
            food.getOrCreateTag().putString(ITEM,id);
            food.getOrCreateTag().putUUID(ContractItems.CARGO,run.getUUID(ContractItems.CARGO));
            if (!plan.add(food)) { hint(p,"Освободите место для продуктов"); return; }
        }
        run.putInt("source",step); run.putInt("step",step+1);
        if (Contracts.commit(p,next,plan,snacks?"Тайник найден • продукты и посылка":"Запасная плата получена • вернитесь к Бодяну"))
            HillContractBlocks.reconcile(p.serverLevel());
    }
    static boolean bound(ItemStack stack) { return stack.hasTag() && stack.getTag().contains(ITEM) && stack.getTag().hasUUID(ContractItems.CARGO); }
    static boolean consumeCargo(ServerPlayer p,CompoundTag run,InventoryPlan plan) {
        if (!run.hasUUID(ContractItems.CARGO)) return true;
        int parcel=0,foodCount=0,board=0;
        var food=food();
        for (int i=0;i<p.getInventory().getContainerSize();i++) {
            var item=p.getInventory().getItem(i);
            if (!bound(item) || !ContractItems.matches(item,run)) continue;
            if (item.is(QuestItem.BODYAN_PARCEL.item())) parcel+=item.getCount();
            else if (!food.isEmpty() && item.is(food.getItem())) foodCount+=item.getCount();
            else if (item.is(QuestItem.CIRCUIT_BOARD.item())) board+=item.getCount();
            if (plan!=null) plan.set(i,ItemStack.EMPTY);
        }
        return run.getInt("source")==0?parcel>=1 && foodCount>=4:board>=1;
    }
    static void discardCargo(ServerPlayer p,CompoundTag run,InventoryPlan plan) { consumeCargo(p,run,plan); }
    static boolean unpack(ServerPlayer p) {
        var held=p.getMainHandItem();
        if (!held.is(QuestItem.BODYAN_PARCEL.item()) || !bound(held)) return false;
        if (!p.isShiftKeyDown()) { hint(p,"Shift + ПКМ — вскрыть • −40 репутации, без оплаты"); return true; }
        var next=TransactionService.journal(p); var run=run(next,"snacks"); long now=System.currentTimeMillis();
        if (p.containerMenu!=p.inventoryMenu || !p.inventoryMenu.getCarried().isEmpty() || !live("snacks",run,now)
                || run.getInt("step")!=1 || !ContractItems.matches(held,run)) { hint(p,"Это не ваша действующая посылка"); return true; }
        var plan=new InventoryPlan(p.getInventory());
        if (!consumeCargo(p,run,plan)) { hint(p,"Нужна вся найденная партия продуктов"); return true; }
        int rare=run.getInt(RARE);
        if (rare<0 || rare>=RARES.size()) return true;
        if (!plan.add(new ItemStack(RARES.get(rare).item()))) { hint(p,"Освободите место для находки"); return true; }
        int old=next.getInt("rep_HILL"),rep=TransactionService.reputation(next,"HILL",-40);
        String notice="Посылка вскрыта • "+(rep-old)+" реп. • без выплаты";
        next.putString("hillSnacksOutcome",notice);
        if (TransactionService.finish(p,next,plan,PlayerWallet.balance(p),"snacks",ContractOutcome.BETRAYAL,now,notice).ok())
            HillContractBlocks.reconcile(p.serverLevel());
        return true;
    }
    static boolean reportReady(ServerPlayer p,UUID attempt) {
        if (!Contracts.eligible(p)) return false;
        var run=run(PlayerWallet.journal(p),"first");
        return live("first",run,System.currentTimeMillis()) && ContractAttempt.matches(run,attempt)
                && run.getInt("step")==1 && Integer.bitCount(seen(run,"first"))==3;
    }
    static Delivery.Scene reportScene() {
        var opts=new ArrayList<Delivery.Option>();
        for (int i=0;i<HillRules.SUSPECTS.size();i++) opts.add(new Delivery.Option("hill_first_"+i,HillRules.SUSPECTS.get(i)));
        return new Delivery.Scene("Ну, кто мои склады обносит? Что удалось выяснить?",List.copyOf(opts));
    }
    static void answerReport(ServerPlayer p,ShopMenu menu,UUID attempt,String answer) {
        if (!menu.stillValid(p) || menu.trader().shop()!=Shop.Station.HILL || !reportReady(p,attempt)) return;
        var next=TransactionService.journal(p); var run=run(next,"first");
        int suspect=run.getInt(SUSPECT);
        if (suspect<0 || suspect>=HillRules.SUSPECTS.size()) return;
        if (!answer.equals("hill_first_"+suspect)) {
            menu.report("Не сходится. Проверь улики в планшете и доложи ещё раз."); return;
        }
        run.putBoolean(REPORT,true);
        ContractSettlement.claim(p,next,Contracts.book.find("first"),run,new InventoryPlan(p.getInventory()),System.currentTimeMillis());
    }
    static String reply(Job job,CompoundTag run) {
        if (!reworked(run)) return null;
        if (job.id().equals("tools")) return "Самому починить не получится, нужен квалифицированный специалист... Я это.. Короче пока, удачи!";
        if (job.id().equals("first")) {
            int i=run.getInt(SUSPECT);
            return i>=0 && i<HillRules.SUSPECTS.size()?"Так вот кто: "+HillRules.SUSPECTS.get(i)+". Спасибо, теперь знаю, с кем разбираться.":null;
        }
        if (job.id().equals("snacks")) return "А вот и мои вещи! И галеты сохранились. Спасибо.";
        if (job.id().equals("patrol")) return "Все три ящика на месте. Ну, с бандитами ещё разберёмся.";
        return null;
    }
    public static UUID patrolAttempt(ServerPlayer p) {
        if (!Contracts.eligible(p)) return null;
        var run=run(PlayerWallet.journal(p),"patrol");
        return live("patrol",run,System.currentTimeMillis()) && run.getInt("step")==0?run.getUUID(ContractAttempt.KEY):null;
    }
    public static int patrolMask(ServerPlayer p,UUID attempt) {
        if (!Objects.equals(patrolAttempt(p),attempt)) return 15;
        var journal=PlayerWallet.journal(p); var run=run(journal,"patrol");
        return journal.contains(RAID_PERIOD) && journal.getLong(RAID_PERIOD)==run.getLong(RAID_PERIOD)?journal.getInt(RAID_MASK)&15:0;
    }
    public static boolean spawned(ServerPlayer p,UUID attempt,int site) {
        if (site<0 || site>=4 || !Objects.equals(patrolAttempt(p),attempt) || (patrolMask(p,attempt)&(1<<site))!=0) return false;
        var journal=TransactionService.journal(p); var run=run(journal,"patrol");
        int mask=patrolMask(p,attempt)|(1<<site);
        journal.putLong(RAID_PERIOD,run.getLong(RAID_PERIOD)); journal.putInt(RAID_MASK,mask);
        return TransactionService.progress(p,journal,new InventoryPlan(p.getInventory()),"").ok();
    }
}
