package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.Performance;
import com.makar.utopia.survival.SupplyRules;
import com.makar.utopia.survival.Supplies;
import com.makar.utopia.boundary.CityBoundaries;
import com.makar.utopia.inventory.InventoryPlan;
import com.makar.utopia.shop.ContractBook.*;
import com.makar.utopia.shop.ContractNetwork.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.*;

import static com.makar.utopia.shop.ContractBook.*;

/** The server owns offers, progression, inventory debits and payout. */
@Mod.EventBusSubscriber(modid = Utopia.MOD_ID)
public final class Contracts {
    static ContractBook book;
    static Map<String,Delivery.Site> sites=Map.of();
    private static final Map<UUID, Session> sessions = new HashMap<>();
    static final String CARGO = "UtopiaCargo";
    private static final String FOUND = "UtopiaFound";
    static final int CANCEL_REPUTATION=2;
    private static final int EXPIRED_REPUTATION=5;
    private static final String SCHEDULE="questSchedule045";
    private static final long EXPIRY_RETRY_MS=10_000;
    private static final long SAVE_NOTICE_MS=60_000;
    enum Settlement { UNCHANGED, SAVED, SAVE_FAILED }

    private static final class Session {
        final DocJobs doc=new DocJobs();
        long revision;
        long period = Long.MIN_VALUE;
        long retryExpiryAt;
        long retryPenaltyAt;
        long retryStocksAt;
        long stockVerificationUntil;
        long nextSaveNotice;
        long portPaymentUntil;
        long reserveUntil;
        BlockPos portCrate;
        long openingUntil;
        BlockPos searchAt;
        String searchJob;
        int searchStep;
        int searchStart;
        List<Job> rotation = List.of();
        List<Card> last = List.of();
        List<Integer> lastReps = List.of();
    }

    private Contracts() {}

    @SubscribeEvent
    public static void start(ServerStartingEvent e) {
        sites=ContractConfig.sites(e.getServer());
        book = ContractConfig.load(e.getServer());
        FieldLoot.load();
        Market.start(e.getServer());
        Antennas.start(e.getServer());
        PortStore.load(e.getServer());
    }

    @SubscribeEvent
    public static void stop(ServerStoppedEvent e) {
        Antennas.stop();
        Market.stop();
        FieldWork.clear();
        sessions.clear();
        book = null;
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) {
            sessions.remove(p.getUUID());
            FieldWork.leave(p);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void login(PlayerEvent.PlayerLoggedInEvent e) {
        if (e.getEntity() instanceof ServerPlayer p && !(p instanceof FakePlayer) && book != null) {
            long now=System.currentTimeMillis();
            if (!PlayerWallet.initialize(p) || !Delivery.migrate(p) || !startSchedule(p,now)
                    || !FieldWork.migrate(p,now)) {
                p.sendSystemMessage(Component.literal("Не удалось сохранить журнал. Перезайдите после проверки диска."));
                return;
            }
            if (!PlayerWallet.retireTablet(p)) p.sendSystemMessage(Component.literal("Не удалось убрать старый планшет. Предмет сохранён."));
            sessions.put(p.getUUID(), new Session());
            FieldWork.join(p);
            Waypoints.sync(p);
            if (!BodyanJobs.settlePenalty(p,now)) sessions.get(p.getUUID()).retryPenaltyAt=now+10000;
            if (!BodyanJobs.migrateStocks(p,PlayerWallet.journal(p))) sessions.get(p.getUUID()).retryStocksAt=now+10000;
            var stage=Delivery.stage(PlayerWallet.journal(p));
            if (settleExpired(p,now)==Settlement.UNCHANGED)
                sync(p,stage==DeliveryRules.Stage.INTRO ? "Холм • Загляни к Бодяну за работой. ПКМ — разговор, Shift + ПКМ — магазин" : "");
        }
    }

    private static boolean eligible(ServerPlayer p) {
        return book != null && sessions.containsKey(p.getUUID()) && p.isAlive() && !p.isSpectator()
                && CityBoundaries.isLesetsk(p.serverLevel());
    }

    private static boolean tablet(ServerPlayer p) {
        return People.viewing(p);
    }

    private static Session session(ServerPlayer p) {
        var s = sessions.get(p.getUUID());
        long period = rotationAt(System.currentTimeMillis());
        if (s.period != period) {
            s.period = period;
            s.rotation = book.rotation(p.getUUID(), period);
        }
        return s;
    }

    static int reputation(ServerPlayer p, Shop.Station trader) {
        return PlayerWallet.journal(p).getInt("rep_" + trader.name());
    }

    static boolean completed(CompoundTag journal, Job job, long period) {
        String key = "done_" + job.id();
        if (!journal.contains(key)) return false;
        long stamp=journal.getLong(key);
        if (job.story() || journal.getLong(SCHEDULE)==period && stamp==day(rotationEnd(period)-1)) return true;
        return job.id().equals(FieldWork.EVENT)?rotationAt(stamp*FieldWork.HOUR)==period:stamp==period;
    }

    private static boolean offered(CompoundTag journal, Job j, Session session) {
        if (j.id().equals(Pressure.ID) && !Pressure.enabled) return false;
        if (j.id().equals(FieldWork.EVENT)) return false;
        if (completed(journal,j,session.period)) return false;
        if (ContractBook.FIELD.contains(j.id()) || ContractBook.SALVAGE.contains(j.id())) return true;
        if (ContractBook.PARTNER.containsKey(j.id())) {
            return ContractBook.PARTNER.get(j.id()).equals(journal.getString("supplySide"))
                    && (!j.id().equals("delivery_doc") || net.minecraftforge.fml.ModList.get().isLoaded("moderndamage"));
        }
        if (!j.story()) return session.rotation.contains(j);
        return book.jobs().stream().filter(other -> other.story() && other.chapter() < j.chapter())
                .allMatch(other -> completed(journal,other,session.period));
    }

    static boolean expired(Job j, CompoundTag run, long now) {
        return j == null || FieldWork.lost(j.id(),run,now) || deadlinePassed(run.getLong("until"),now)
                || run.getInt("step") < 0 || run.getInt("step") > j.steps().size();
    }

    static void remove(CompoundTag journal, String id) {
        if (FIELD.contains(id)) {
            var run=journal.getCompound("active").getCompound(id);
            for (String key:FieldWork.SCANS) {
                var scan=journal.getCompound(key);
                if (id.equals(scan.getString("job")) && run.hasUUID(Antennas.ATTEMPT)
                        && scan.hasUUID(Antennas.ATTEMPT)
                        && run.getUUID(Antennas.ATTEMPT).equals(scan.getUUID(Antennas.ATTEMPT))) journal.remove(key);
            }
        }
        journal.getCompound("active").remove(id);
        if (id.equals(journal.getString("track"))) journal.remove("track");
    }

    private static boolean accept(ServerPlayer p,CompoundTag journal, Job job, long now) {
        var active = journal.getCompound("active");
        var run = new CompoundTag();
        run.putLong("until",now+MINUTE*job.duration());
        if (job.id().equals("quiet")) journal.remove("quietOutcome");
        if (job.id().equals("stocks")) {
            if (!StockBatch.bind(p.serverLevel(),run,false)) return false;
            journal.remove("stocksOutcome");
        }
        if (ContractBook.FIELD.contains(job.id()) && !job.id().equals(FieldWork.EVENT)) {
            run.putUUID(Antennas.ATTEMPT,UUID.randomUUID());
            var route=FieldRules.route(java.util.concurrent.ThreadLocalRandom.current());
            run.putInt("roofIndex",route.start());
            run.putInt("cacheIndex",route.cache());
        }
        DocJobs.start(journal,job,run);
        active.put(job.id(),run);
        journal.put("active",active);
        journal.putString("track",job.id());
        return true;
    }

    private static void error(ServerPlayer p, String message) {
        p.displayClientMessage(Component.literal(message),true);
        sync(p,message);
    }

    static boolean save(ServerPlayer p, CompoundTag next, InventoryPlan plan, long balance, String notice) {
        return save(p,next,plan,balance,notice,List.of(),null);
    }

    static boolean saveField(ServerPlayer p, CompoundTag next, InventoryPlan plan, String notice, Antennas.Change change) {
        return save(p,next,plan,PlayerWallet.balance(p),notice,List.of(),change);
    }

    private static boolean save(ServerPlayer p, CompoundTag next, InventoryPlan plan, long balance, String notice,
                                List<Shop.Station> missed,Antennas.Change change) {
        var oldLease=Market.port();
        var oldPressure=Market.pressure();
        if (!Antennas.commit(p,next,change,()->Market.commit(p,plan.changes(),balance,next,null,missed))) {
            var session=sessions.get(p.getUUID());
            long now=System.currentTimeMillis();
            if (session==null || now>=session.nextSaveNotice) {
                if (session!=null) session.nextSaveNotice=now+SAVE_NOTICE_MS;
                error(p,"Не удалось сохранить прогресс");
            }
            return false;
        }
        if (oldLease!=Market.port() && CityBoundaries.isLesetsk(p.serverLevel())) PortStore.refresh(p.serverLevel());
        if (oldPressure!=Market.pressure() && CityBoundaries.isLesetsk(p.serverLevel()))
            Pressure.barrels(p.serverLevel(),Market.pressure(),System.currentTimeMillis());
        p.inventoryMenu.broadcastChanges();
        if (p.containerMenu instanceof ShopMenu menu && menu.stillValid(p)) {
            menu.sync();
            menu.refreshConversation();
        }
        sync(p,notice);
        return true;
    }

    private static boolean startSchedule(ServerPlayer p,long now) {
        var journal=PlayerWallet.journal(p);
        if (journal.contains(SCHEDULE)) return true;
        var next=journal.copy();
        migrateSchedule(next,now);
        return PlayerWallet.initialize(p) && PlayerWallet.commit(p,Map.of(),PlayerWallet.balance(p),next);
    }

    static void migrateSchedule(CompoundTag next,long now) {
        if (next.contains(SCHEDULE)) return;
        next.putLong(SCHEDULE,rotationAt(now));
        var active=next.getCompound("active");
        var backups=new CompoundTag();
        for (var id:active.getAllKeys()) {
            var job=book.find(id);
            var run=active.getCompound(id);
            if (job==null || run.getLong("until")>0) continue;
            backups.put(id,run.copy());
            long until=now+MINUTE*job.duration();
            if (id.equals(FieldWork.EVENT)) until=Math.min(until,FieldWork.nextHour(now));
            run.putLong("until",until);
        }
        if (!backups.isEmpty()) next.put("questRunsBefore045",backups);
        var training=Delivery.stage(next);
        if (training.timed() && !next.contains(Delivery.UNTIL))
            next.putLong(Delivery.UNTIL,now+MINUTE*training.minutes());
        var trust=TrustStory.state(next);
        if (trust.running() && !next.getCompound(TrustStory.KEY).contains(TrustStory.UNTIL))
            next.getCompound(TrustStory.KEY).putLong(TrustStory.UNTIL,now+MINUTE*trust.episode().minutes());
    }

    static String penalty(CompoundTag journal,Shop.Station trader,int amount) {
        String key="rep_"+trader.name();
        int previous=journal.getInt(key);
        int updated=DeliveryRules.reputation(previous,-amount);
        journal.putInt(key,updated);
        return previous>updated?" • −"+(previous-updated)+" реп.":"";
    }

    static boolean commit(ServerPlayer p, CompoundTag next, InventoryPlan plan, String notice) {
        if (!PlayerWallet.initialize(p)) {
            error(p,"Не удалось открыть кошелёк");
            return false;
        }
        return save(p,next,plan,PlayerWallet.balance(p),notice);
    }

    static void request(ServerPlayer p, Request request) {
        if (!eligible(p)) return;
        var s = session(p);
        long now = System.currentTimeMillis();
        Shop.Station station = p.containerMenu instanceof ShopMenu m && m.stillValid(p) ? m.trader().shop() : null;
        boolean remote = p.containerMenu == p.inventoryMenu && tablet(p);
        if (!remote && station == null) return;
        if (remote && request.action()!=Action.OPEN && request.action()!=Action.TRACK) return;
        var journal = PlayerWallet.journal(p).copy();
        var active = journal.getCompound("active");
        if (request.action()==Action.OPEN) {
            var plan=new InventoryPlan(p.getInventory());
            var progress=advance(p,journal,plan,Kind.TABLET,"*",1);
            if (!progress.isEmpty()) commit(p,journal,plan,progress);
            else sync(p,"");
            return;
        }
        if (request.action()==Action.TRACK && request.revision()==s.revision &&
                (Delivery.trackable(journal,request.id()) || FieldWork.canTrack(journal,request.id(),now)
                        || TrustTasks.trackable(journal,request.id()))) {
            if (request.id().equals(journal.getString("track"))) journal.remove("track");
            else journal.putString("track",request.id());
            commit(p,journal,new InventoryPlan(p.getInventory()),"");
            return;
        }
        var job = book.find(request.id());
        if (job!=null && job.story()) return;
        if (job == null || request.revision() != s.revision) { sync(p,""); return; }
        boolean local = station != null && station.name().equals(job.trader());
        if (!remote && !local) return;
        var run = active.getCompound(job.id());
        var plan = new InventoryPlan(p.getInventory());
        if (request.action() == Action.TAKE) {
            if (active.contains(job.id()) || !offered(journal,job,s)) { sync(p,""); return; }
            if (FieldWork.contractCount(active) >= 3) { error(p,"Уже взято три контракта"); return; }
            if (ContractBook.FIELD.contains(job.id()) && FieldWork.busy(active)) {
                error(p,"Сначала заверши текущий поиск груза"); return;
            }
            long fee=100L*ContractBook.fee(job.id());
            if (PlayerWallet.balance(p)<fee) { error(p,"Недостаточно денег за частоту"); return; }
            if (!DocJobs.available(job)) { error(p,"Для заказа нужны медикаменты Modern Damage Control"); return; }
            if (!accept(p,journal,job,now)) {
                error(p,"Сейчас нет подтверждённой партии в Порту. Загляните позже.");
                return;
            }
            if (job.id().equals(Pressure.ID) && !Pressure.issue(p,journal,plan,false)) return;
            if (portJob(job) && !PortStore.issue(p,journal,plan)) return;
            journal.remove("kept_"+job.id());
            if (local) advance(p,journal,plan,Kind.TALK,station.name(),1);
            if (save(p,journal,plan,PlayerWallet.balance(p)-fee,"Принят контракт «" + job.title() + "»")) {
                if (portJob(job) && PortStore.run(journal).getBoolean("bonus"))
                    p.sendSystemMessage(Component.literal(PortStore.LINE));
                FieldWork.sound(p,Utopia.NOTICE);
            }
            return;
        }
        if (!active.contains(job.id()) || expired(job,run,now)) { sync(p,""); return; }
        switch (request.action()) {
            case CANCEL -> {
                if (job.story()) return;
                if (job.id().equals("stocks")) {
                    var state=StockBatch.state(p.serverLevel(),run);
                    if (state==StockBatch.State.VERIFYING) { error(p,"Партия ещё проверяется"); return; }
                    if (state==StockBatch.State.INTERRUPTED) { closeStocks(p,journal,run,now); return; }
                }
                if (portJob(job)) PortStore.returned(p,journal,plan,false);
                Pressure.takeNote(p,run,plan);
                consumeCargo(p,run,plan);
                DocJobs.cancel(p,run,plan);
                remove(journal,job.id());
                var loss=job.id().equals(FieldWork.EVENT) && run.getInt("step")<2 ? ""
                        : penalty(journal,Shop.Station.valueOf(job.trader()),CANCEL_REPUTATION);
                commit(p,journal,plan,"Контракт отменён"+loss);
            }
            case TRACK -> {
                if (job.id().equals(journal.getString("track"))) journal.remove("track");
                else journal.putString("track",job.id());
                commit(p,journal,plan,"");
            }
            case CLAIM -> {
                if (run.hasUUID(Pressure.KEY)) {
                    if (local && p.containerMenu instanceof ShopMenu menu) menu.refreshConversation();
                    return;
                }
                if (local) claim(p,journal,job,run,plan,now);
            }
            default -> { }
        }
    }

    private static SupplyRules.Bonus foodBonus(ServerPlayer p,Job job,long now) {
        return SupplyRules.quest(p.getUUID(),job.id(),job.story()?0:rotationAt(now));
    }

    static void answerPressure(ServerPlayer p,String answer) {
        var journal=PlayerWallet.journal(p).copy();
        var run=Pressure.run(journal);
        var scene=Pressure.scene(run);
        var current=Market.pressure();
        if (!eligible(p) || !(p.containerMenu instanceof ShopMenu menu) || !menu.stillValid(p)
                || menu.trader().shop()!=Shop.Station.HILL || scene==null || !scene.options().get(0).id().equals(answer)
                || current==null || !current.id().equals(run.getUUID(Pressure.KEY)) || !p.getUUID().equals(current.owner())) return;
        var plan=new InventoryPlan(p.getInventory());
        if (answer.equals("pressure_yes")) {
            run.putBoolean("briefed",true);
            commit(p,journal,plan,"Прочитайте записку Бодяна");
        } else if (answer.equals("pressure_done") && run.getInt("step")==1) {
            claim(p,journal,book.find(Pressure.ID),run,plan,System.currentTimeMillis());
        }
    }

    private static Step objective(Job job,CompoundTag run,int index) {
        if (index==0 && portJob(job)) {
            var port=Market.port();
            if (!run.hasUUID(PortStore.KEY) || port!=null && !port.bulk() && port.id().equals(run.getUUID(PortStore.KEY)))
                return new Step(Kind.ITEM,"minecraft:gunpowder",64,"Принесите найденный порох",null);
        }
        if (index==0 && job.id().equals(Pressure.ID) && !run.hasUUID(Pressure.KEY))
            return new Step(Kind.ITEM,"utopia:energy_drink",3,"Принесите найденные энергетики",null);
        // Orders accepted before 0.5.2 keep the previous delivery requirements.
        if (!run.hasUUID(DocRules.KEY) && DocRules.courier(job.id()) && index==0) return job.step(1);
        if (!run.hasUUID(DocRules.KEY) && job.id().equals("pharmacy") && index==1)
            return new Step(Kind.ITEM,"moderndamage:sterile_gauze",3,"Принеси найденную марлю",null);
        return job.step(index);
    }

    private static void claim(ServerPlayer p, CompoundTag journal, Job job, CompoundTag run,
                              InventoryPlan plan, long now) {
        if (expired(job,run,now)) return;
        if (!job.id().equals(FieldWork.EVENT) && completed(journal,job,rotationAt(now))) return;
        BodyanRules.Report report=null;
        if (job.id().equals("stocks") && !StockBatch.legacyDone(run)) {
            var state=StockBatch.state(p.serverLevel(),run);
            if (state==StockBatch.State.VERIFYING) { error(p,"Партия ещё проверяется"); return; }
            int counted=StockBatch.seen(run).cardinality();
            int total=run.getLongArray("batch").length;
            if (counted>0) report=BodyanRules.report(counted,total);
            if (state==StockBatch.State.INTERRUPTED && (report==null || report.reputation()<0)) {
                closeStocks(p,journal,run,now);
                return;
            }
            if (report==null) { error(p,"Сначала посчитайте хотя бы один ящик"); return; }
        }
        var step = objective(job,run,run.getInt("step"));
        Pressure.takeNote(p,run,plan);
        if (step != null && (!step.delivery() || delivery(p,step,plan,run) < step.count())) {
            error(p,"Выполните все цели и принесите предметы");
            return;
        }
        boolean pharmacy=job.id().equals("pharmacy") && run.hasUUID(DocRules.KEY);
        if (pharmacy && !DocJobs.handIn(p,run,plan)) {
            error(p,"Принесите все медикаменты из обысканных ящиков");
            return;
        }
        if (run.hasUUID(PortStore.KEY)) {
            if (PortStore.card(p,run)<0) { error(p,"Верните карту Порта"); return; }
            PortStore.returned(p,journal,plan,false);
        }
        if (!consumeCargo(p,run,plan)) { error(p,"Вернитесь за потерянным грузом"); return; }
        if (job.reward() != null) {
            var item = ForgeRegistries.ITEMS.getValue(ResourceLocation.tryParse(job.reward()));
            if (item == null || item == Items.AIR || !plan.add(new ItemStack(item,job.amount()))) {
                error(p,"Нет места для награды или предмет недоступен");
                return;
            }
        }
        if (!PlayerWallet.initialize(p)) { error(p,"Не удалось открыть кошелёк"); return; }
        var medicines=pharmacy?DocJobs.result(run):null;
        boolean oldPharmacy=job.id().equals("pharmacy") && !pharmacy;
        int dollars=job.dollars(), reputation=job.reputation();
        if (report!=null) { dollars=report.dollars(); reputation=report.reputation(); }
        if (medicines!=null) { dollars=medicines.dollars(); reputation=medicines.reputation(); }
        if (oldPharmacy) { dollars=25; reputation=10; }
        var bonus=pharmacy?null:report==null?foodBonus(p,job,now):report.gift()?SupplyRules.Bonus.BAR:null;
        if (bonus!=null && !plan.add(Supplies.bonus(bonus))) {
            error(p,"Освободите место для награды: "+bonus.title);
            return;
        }
        long reward = 100L * dollars;
        if (Long.MAX_VALUE - PlayerWallet.balance(p) < reward) { error(p,"Достигнут предел баланса"); return; }
        String key = "rep_" + job.trader();
        int old = journal.getInt(key);
        int rep = DeliveryRules.reputation(old,reputation);
        journal.putInt(key,rep);
        if (job.id().equals("quiet") || job.id().equals("stocks")) journal.remove("kept_"+job.id());
        recordCompletion(journal,job.id(),run,now);
        var oldStory=TrustStory.state(journal);
        if (report==null || dollars>0) TrustStory.order(journal,job.trader(),now);
        var story=TrustStory.state(journal);
        remove(journal,job.id());
        String level = ContractBook.level(old) < ContractBook.level(rep)
                ? " • " + ContractBook.LEVELS.get(ContractBook.level(rep)) : "";
        String payout="$"+dollars+" • "+(rep>old?"+":"")+(rep-old)+" реп.";
        if (job.id().equals("pharmacy")) journal.putString("pharmacyOutcome",payout);
        if (report!=null) journal.putString("stocksOutcome",payout+(report.gift()?" • "+bonus.title:""));
        var summary="Сдано • "+payout+level;
        if (!oldStory.equals(story)) summary=TrustTasks.notice(story)+"\n"+summary;
        if (bonus!=null) summary+=" • "+bonus.title;
        if (save(p,journal,plan,PlayerWallet.balance(p)+reward,summary)) {
            String reply=report!=null?report.reply():medicines!=null?medicines.reply():null;
            if (reply!=null && p.containerMenu instanceof ShopMenu menu)
                menu.report(reply+"\n\n"+summary);
            FieldWork.sound(p,reward>=4000?Utopia.LARGE:Utopia.TRADE);
        }
    }

    static void recordCompletion(CompoundTag journal,String id,CompoundTag run,long now) {
        journal.putLong("done_"+id,id.equals(FieldWork.EVENT)?run.getLong("event"):rotationAt(now));
    }

    // Market and People already exclude kept_* outcomes from supply and completed deliveries.
    static void recordAlternative(CompoundTag journal,String id,CompoundTag run,long now) {
        if (!journal.contains("completedCount")) journal.putInt("completedCount",People.contracts(journal));
        recordCompletion(journal,id,run,now);
        journal.putBoolean("kept_"+id,true);
    }

    private static void closeStocks(ServerPlayer p,CompoundTag journal,CompoundTag run,long now) {
        recordAlternative(journal,"stocks",run,now);
        remove(journal,"stocks");
        journal.putString("stocksOutcome","Партия недоступна • без выплаты и штрафа");
        commit(p,journal,new InventoryPlan(p.getInventory()),"Партия недоступна • заказ закрыт без выплаты и штрафа");
    }

    public static void markFound(ItemStack stack) {
        if (!stack.isEmpty()) stack.getOrCreateTag().putBoolean(FOUND,true);
    }

    private static boolean portJob(Job job) { return job.id().equals("junk") && job.trader().equals("HILL"); }

    private static int delivery(ServerPlayer p, Step step, InventoryPlan plan,CompoundTag run) {
        int count = 0;
        Set<UUID> owners = new HashSet<>();
        int slots=run.hasUUID(DocRules.KEY)?p.getInventory().getContainerSize():36;
        for (int i=0; i<slots && count < step.count(); i++) {
            var stack = p.getInventory().getItem(i);
            var tag = stack.getTag();
            if (stack.isEmpty() || tag == null) continue;
            if ((run.hasUUID(DocRules.KEY) || tag.hasUUID(DocRules.KEY)) && !DocJobs.belongs(tag,run)) continue;
            if (run.hasUUID(PortStore.KEY) && (!tag.hasUUID(PortStore.KEY)
                    || !run.getUUID(PortStore.KEY).equals(tag.getUUID(PortStore.KEY)))) continue;
            if (step.kind() == Kind.TAGS) {
                if (!stack.is(Utopia.DOG_TAG.get()) || !tag.hasUUID("Owner") || !tag.hasUUID("Death")
                        || p.getUUID().equals(tag.getUUID("Owner")) || !owners.add(tag.getUUID("Owner"))) continue;
            } else if (!tag.getBoolean(FOUND) ||
                    !step.target().equals(String.valueOf(ForgeRegistries.ITEMS.getKey(stack.getItem())))) continue;
            int take = step.kind() == Kind.TAGS ? 1 : Math.min(step.count()-count,stack.getCount());
            if (plan != null) plan.set(i,take == stack.getCount() ? ItemStack.EMPTY : stack.copyWithCount(stack.getCount()-take));
            count += take;
        }
        return count;
    }

    static boolean consumeCargo(ServerPlayer p, CompoundTag run, InventoryPlan plan) {
        if (!run.hasUUID(CARGO)) return true;
        for (int i=0; i<p.getInventory().getContainerSize(); i++) {
            var stack = p.getInventory().getItem(i);
            var tag = stack.getTag();
            if (tag != null && tag.hasUUID(CARGO) && tag.getUUID(CARGO).equals(run.getUUID(CARGO))) {
                if (plan != null) plan.set(i,ItemStack.EMPTY);
                return true;
            }
        }
        return false;
    }

    private static void reset(CompoundTag run, int index) {
        run.remove(CARGO);
        run.remove("source");
        run.putInt("step",index);
        run.remove("count");
    }

    private static Kind zoneEvent(ServerPlayer p,Step step,String area) {
        return step.kind()==Kind.NIGHT && area.equals("PIER") && p.serverLevel().isNight()?Kind.NIGHT:Kind.ZONE;
    }

    private static String advance(ServerPlayer p, CompoundTag journal, InventoryPlan plan, Kind kind, String key, int amount) {
        var active = journal.getCompound("active");
        String message = "";
        for (var id : active.getAllKeys()) {
            var job = book.find(id);
            var run = active.getCompound(id);
            if (expired(job,run,System.currentTimeMillis())) continue;
            int index = run.getInt("step");
            var step = job.step(index);
            if (step == null || step.delivery()) continue;
            Kind event = kind==Kind.ZONE ? zoneEvent(p,step,key) : kind;
            var before = new Progress(index,run.getInt("count"));
            var after = job.advance(before,event,key,amount);
            if (after.equals(before) || !consumeCargo(p,run,null)) continue;
            if (after.step() == index) {
                run.putInt("count",after.count());
                message = job.title() + " • " + after.count() + "/" + step.count();
                continue;
            }
            if (step.kind() == Kind.HAND) {
                consumeCargo(p,run,plan);
                run.remove(CARGO);
            }
            if (step.cargo() != null) {
                var cargo = QuestItem.cargo(job.id());
                var token = UUID.randomUUID();
                cargo.setHoverName(Component.literal("§6" + step.cargo()));
                cargo.getOrCreateTag().putUUID(CARGO,token);
                if (!plan.add(cargo)) {
                    if (p.tickCount % 40 == 0 || kind != Kind.ZONE)
                        p.displayClientMessage(Component.literal("Освободите место для груза"),true);
                    continue;
                }
                run.putUUID(CARGO,token);
                run.putInt("source",index);
            }
            run.remove("count");
            run.putInt("step",index+1);
            var next = job.step(index+1);
            message = job.title() + " • " + (next == null ? "Можно сдавать" : next.text());
        }
        return message;
    }

    private static void signal(ServerPlayer p, Kind kind, String key) {
        if (!eligible(p)) return;
        var current=PlayerWallet.journal(p);
        if (current.getCompound("active").isEmpty() && !TrustStory.state(current).running()) return;
        var journal = PlayerWallet.journal(p).copy();
        var plan = new InventoryPlan(p.getInventory());
        var message = advance(p,journal,plan,kind,key,1);
        if ((kind==Kind.OPEN && TrustStory.progress(journal,TrustStory.Goal.OPEN,key))
                || (kind==Kind.VISIT && TrustStory.progress(journal,TrustStory.Goal.SEARCH,key)))
            message=TrustTasks.notice(TrustStory.state(journal));
        if (!message.isEmpty()) commit(p,journal,plan,message);
    }

    static boolean purchase(ServerPlayer p, Shop.Station trader, ShopCatalog.Product product, InventoryPlan plan, long balance) {
        var trade=new Market.Change(trader,product,-product.quantity());
        if (!eligible(p) || PlayerWallet.journal(p).getCompound("active").isEmpty())
            return Market.commit(p,plan.changes(),balance,null,trade);
        var journal = PlayerWallet.journal(p).copy();
        String message = advance(p,journal,plan,Kind.BUY,product.itemId().toString(),product.quantity());
        boolean ok = Market.commit(p,plan.changes(),balance,journal,trade);
        if (ok && !message.isEmpty()) {
            if (p.containerMenu instanceof ShopMenu menu) menu.refreshConversation();
            sync(p,message);
        }
        return ok;
    }

    static void talk(ServerPlayer p, Shop.Station station) {
        signal(p,Kind.TALK,station.name());
        signal(p,Kind.HAND,station.name());
        sync(p,"");
    }

    public static void openCrate(ServerPlayer p, BlockPos pos) {
        if (!eligible(p)) return;
        var area=CityBoundaries.contractArea(p.serverLevel(),pos.getX()+0.5,pos.getZ()+0.5);
        if ("PORT".equals(area)) {
            var s=session(p);
            s.portCrate=pos.immutable();
            s.openingUntil=p.serverLevel().getGameTime()+100;
        }
        signal(p,Kind.OPEN,area);
    }

    public static void portLoot(net.minecraft.server.level.ServerLevel level,BlockPos pos,List<ItemStack> rewards) {
        for (var p : level.players()) {
            var s=sessions.get(p.getUUID());
            if (s==null || !pos.equals(s.portCrate)) continue;
            s.portCrate=null;
            if (!eligible(p) || level.getGameTime()>s.openingUntil || p.containerMenu!=p.inventoryMenu
                    || !pos.closerToCenterThan(p.position(),8)) continue;
            for (var stack:rewards) {
                if (stack.isEmpty()) continue;
                var quote=ShopCatalog.quote(stack);
                if (quote!=null && quote.restriction()==ShopMenu.Result.NONE && !quote.gun()) {
                    if (Delivery.finding(p,stack)) stack.shrink(1);
                    break;
                }
            }
        }
    }

    static boolean confirmReserve(ServerPlayer p,boolean shift) {
        var s=session(p);
        long now=p.serverLevel().getGameTime();
        if (!shift) { s.reserveUntil=now+300; return false; }
        boolean ok=s.reserveUntil>now;
        s.reserveUntil=0;
        return ok;
    }

    @SubscribeEvent(priority=EventPriority.HIGH)
    public static void use(net.minecraftforge.event.entity.player.PlayerInteractEvent.RightClickBlock e) {
        if (e.getHand()!=net.minecraft.world.InteractionHand.MAIN_HAND || !(e.getEntity() instanceof ServerPlayer p)
                || !eligible(p) || p.containerMenu!=p.inventoryMenu || !p.inventoryMenu.getCarried().isEmpty()) return;
        if (!Antennas.loaded(p.serverLevel(),e.getPos())) return;
        if (DocJobs.use(p,e.getPos()) || BodyanJobs.use(p,e.getPos()) || FieldWork.use(p,e.getPos(),e.getFace()) || Delivery.point(p,e.getPos(),p.isShiftKeyDown())
                || inspect(p,e.getPos())) {
            e.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
            e.setCanceled(true);
        }
    }

    @SubscribeEvent(priority=EventPriority.HIGH)
    public static void unpack(net.minecraftforge.event.entity.player.PlayerInteractEvent.RightClickItem e) {
        if (e.getHand()==net.minecraft.world.InteractionHand.MAIN_HAND && e.getEntity() instanceof ServerPlayer p
                && eligible(p) && (p.getMainHandItem().is(QuestItem.STASH_PACKAGE.item()) && BodyanJobs.radio(p)
                || p.isShiftKeyDown() && p.getMainHandItem().is(Utopia.PACKAGE.get()) && FieldWork.open(p))) {
            e.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
            e.setCanceled(true);
        }
    }

    static void answerRadio(ServerPlayer p,Conversation.Selection selection) {
        if (eligible(p) && selection.menu()==-1) BodyanJobs.answer(p,selection);
    }

    private static boolean inspect(ServerPlayer p,BlockPos pos) {
        if (!p.isShiftKeyDown() || !p.getMainHandItem().isEmpty() || !pos.closerToCenterThan(p.position(),6)) return false;
        var story=TrustStory.state(PlayerWallet.journal(p));
        if (story.phase()==TrustStory.Phase.ACTIVE && story.episode().goal()==TrustStory.Goal.SEARCH) {
            var point=TrustTasks.location(story.episode());
            if (point.contains(pos.getX(),pos.getZ()) && point.contains(p.getX(),p.getZ()))
                return beginSearch(p,pos,story.episode().id(),0);
        }
        var active=PlayerWallet.journal(p).getCompound("active");
        for (String id:active.getAllKeys()) {
            var job=book.find(id);
            var run=active.getCompound(id);
            if (expired(job,run,System.currentTimeMillis())) continue;
            var step=job.step(run.getInt("step"));
            if (step==null || step.kind()!=Kind.VISIT) continue;
            var point=book.points().get(step.target());
            if (!point.contains(pos.getX(),pos.getZ()) || !point.contains(p.getX(),p.getZ())) continue;
            return beginSearch(p,pos,id,run.getInt("step"));
        }
        return false;
    }

    private static boolean beginSearch(ServerPlayer p,BlockPos pos,String id,int step) {
        var search=session(p);
        if (search.searchAt!=null) return true;
        search.searchAt=pos.immutable();
        search.searchStart=p.tickCount;
        search.searchJob=id;
        search.searchStep=step;
        p.displayClientMessage(Component.literal("Обыск • оставайтесь рядом 4 секунды"),true);
        FieldWork.sound(p,Utopia.BEEP);
        return true;
    }

    private static void search(ServerPlayer p,Session s,long now) {
        var pos=s.searchAt;
        if (pos==null) return;
        var active=PlayerWallet.journal(p).getCompound("active");
        var job=book.find(s.searchJob);
        var run=active.getCompound(s.searchJob);
        var story=TrustStory.state(PlayerWallet.journal(p));
        boolean personal=story.phase()==TrustStory.Phase.ACTIVE && story.episode().id().equals(s.searchJob)
                && story.episode().goal()==TrustStory.Goal.SEARCH && TrustTasks.location(story.episode()).contains(pos.getX(),pos.getZ());
        if ((!personal && (!active.contains(s.searchJob) || expired(job,run,now) || s.searchStep!=run.getInt("step")))
                || !pos.closerToCenterThan(p.position(),6) || p.containerMenu!=p.inventoryMenu
                || p.serverLevel().isEmptyBlock(pos)) {
            s.searchAt=null;
            p.displayClientMessage(Component.literal("Обыск прерван"),true);
            return;
        }
        int remaining=80-(p.tickCount-s.searchStart);
        if (remaining>0) {
            p.displayClientMessage(Component.literal("Обыск • "+((remaining+19)/20)+" с"),true);
            return;
        }
        s.searchAt=null;
        if (personal) {
            signal(p,Kind.VISIT,story.episode().target());
            return;
        }
        var step=job.step(s.searchStep);
        if (step!=null && step.kind()==Kind.VISIT) signal(p,Kind.VISIT,step.target());
    }

    @SubscribeEvent
    public static void pickup(PlayerEvent.ItemPickupEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer receiver)
                || !(e.getOriginalEntity().getOwner() instanceof ServerPlayer giver) || giver == receiver) return;
        var id = ForgeRegistries.ITEMS.getKey(e.getStack().getItem());
        if (id != null && id.getNamespace().equals("moderndamage") && giver.distanceToSqr(receiver) <= 144)
            signal(giver,Kind.GIFT,"*");
    }

    @SubscribeEvent
    public static void respawn(PlayerEvent.PlayerRespawnEvent e) {
        if (e.isEndConquered() || !(e.getEntity() instanceof ServerPlayer p) || !sessions.containsKey(p.getUUID())) return;
        session(p).doc.reset();
        session(p).reserveUntil=0;
        session(p).searchAt=null;
        FieldWork.leave(p);
        session(p).portCrate=null;
        var journal = PlayerWallet.journal(p).copy();
        var active = journal.getCompound("active");
        var plan = new InventoryPlan(p.getInventory());
        boolean changed = false;
        for (String id : active.getAllKeys()) {
            Job job = book.find(id);
            if (job != null && job.oneLife()) {
                var run = active.getCompound(id);
                consumeCargo(p,run,plan);
                reset(run,0);
                changed = true;
            }
        }
        if (changed) commit(p,journal,plan,"Цели за одну жизнь сброшены");
    }

    @SubscribeEvent
    public static void tick(TickEvent.PlayerTickEvent e) {
        if (e.phase != TickEvent.Phase.END || !(e.player instanceof ServerPlayer p)
                || p.tickCount % 2 != 0 || !eligible(p)) return;
        long started=Performance.Time.CONTRACT_TICK.start();
        try { tickPlayer(p); }
        finally { Performance.Time.CONTRACT_TICK.end(started); }
    }

    // Avoid copying the journal and inventory until a step could advance or cargo was lost.
    private static String progressArea(ServerPlayer p,CompoundTag active,long now) {
        boolean checkCargo=p.containerMenu==p.inventoryMenu && p.inventoryMenu.getCarried().isEmpty();
        String area=null;
        for (String id:active.getAllKeys()) {
            var run=active.getCompound(id);
            var job=book.find(id);
            if (expired(job,run,now)) continue;
            boolean lost=checkCargo && run.hasUUID(CARGO) && !consumeCargo(p,run,null);
            var step=job.step(run.getInt("step"));
            if (!lost && (step==null || step.kind()!=Kind.ZONE && step.kind()!=Kind.NIGHT)) continue;
            if (area==null) area=CityBoundaries.contractArea(p.serverLevel(),p.getX(),p.getZ());
            if (lost || step.matches(zoneEvent(p,step,area),area)) return area;
        }
        return null;
    }

    private static void tickPlayer(ServerPlayer p) {
        long now = System.currentTimeMillis();
        sessions.get(p.getUUID()).doc.tick(p,now);
        if (p.tickCount%10!=0) return;
        var session=sessions.get(p.getUUID());
        boolean rotated = session.period != rotationAt(now);
        if (now>=session.retryPenaltyAt && !BodyanJobs.settlePenalty(p,now)) session.retryPenaltyAt=now+10000;
        if (now>=session.retryStocksAt && !BodyanJobs.migrateStocks(p,PlayerWallet.journal(p)))
            session.retryStocksAt=now+10000;
        if (settleExpired(p,now)==Settlement.SAVED) return;
        BodyanJobs.tick(p,now);
        FieldWork.tick(p,now);
        search(p,sessions.get(p.getUUID()),now);
        var journal = PlayerWallet.journal(p);
        if (p.tickCount%20==0) Delivery.highlight(p,journal);
        var active = journal.getCompound("active");
        String area=active.isEmpty()?null:progressArea(p,active,now);
        if (area!=null) {
            var next = journal.copy();
            var plan = new InventoryPlan(p.getInventory());
            String message = "";
            for (var id : active.getAllKeys()) {
                Job job = book.find(id);
                var run = next.getCompound("active").getCompound(id);
                if (expired(job,run,now)) continue;
                if (p.containerMenu == p.inventoryMenu && p.inventoryMenu.getCarried().isEmpty()
                        && !consumeCargo(p,run,null)) {
                    if (id.equals(FieldWork.EVENT)) {
                        remove(next,id);
                        message="Груз эфира утерян";
                        continue;
                    }
                    if (id.equals("quiet")) BodyanJobs.lost(run);
                    reset(run,run.getInt("source"));
                    message = "Груз потерян • вернитесь к точке получения";
                }
            }
            String progress = advance(p,next,plan,Kind.ZONE,area,1);
            if (!progress.isEmpty()) message = progress;
            if (!message.isEmpty()) { commit(p,next,plan,message); return; }
        }
        if (rotated) sync(p,"");
        else if (!active.isEmpty() && (tablet(p) || p.containerMenu instanceof ShopMenu) && p.tickCount % 20 == 0)
            publish(p,"",false);
    }

    static boolean confirmPortPayment(ServerPlayer p,long now) {
        var session=sessions.get(p.getUUID());
        if (session==null) return false;
        boolean confirmed=p.isShiftKeyDown() && now<session.portPaymentUntil;
        session.portPaymentUntil=confirmed?0:now+15000;
        return confirmed;
    }

    static Settlement settleExpired(ServerPlayer p,long now) {
        var session=sessions.get(p.getUUID());
        if (session==null) return Settlement.UNCHANGED;
        if (now<session.retryExpiryAt) return Settlement.SAVE_FAILED;
        // Always start from the last committed journal and current slots. Other work can
        // complete during the retry interval, so retaining a failed inventory plan is unsafe.
        var current=PlayerWallet.journal(p);
        var active=current.getCompound("active");
        var overdue=new ArrayList<>(active.getAllKeys().stream()
                .filter(id->expired(book.find(id),active.getCompound(id),now)).toList());
        // A player can reconnect before the port survey finishes. Delay only this
        // settlement, without extending eligibility to count crates or claim a reward.
        if (overdue.contains("stocks")
                && StockBatch.state(p.serverLevel(),active.getCompound("stocks"))==StockBatch.State.VERIFYING) {
            if (session.stockVerificationUntil==0) session.stockVerificationUntil=now+MINUTE;
            if (now<session.stockVerificationUntil) overdue.remove("stocks");
        } else session.stockVerificationUntil=0;
        boolean training=Delivery.expired(current,now);
        var trust=TrustStory.state(current);
        boolean personal=trust.running() && TrustStory.expired(current,now);
        if (overdue.isEmpty() && !training && !personal) return Settlement.UNCHANGED;
        var next=current.copy();
        var plan=new InventoryPlan(p.getInventory());
        var missed=new ArrayList<Shop.Station>();
        var notices=new ArrayList<String>();
        for (String id:overdue) {
            var job=book.find(id);
            var run=active.getCompound(id);
            if (id.equals("junk")) PortStore.returned(p,next,plan,true);
            Pressure.takeNote(p,run,plan);
            consumeCargo(p,run,plan);
            DocJobs.cancel(p,run,plan);
            remove(next,id);
            if (id.equals("stocks") && StockBatch.state(p.serverLevel(),run)!=StockBatch.State.AVAILABLE)
                notices.add("Партия недоступна • заказ закрыт без штрафа");
            else if (id.equals(FieldWork.EVENT) && run.getInt("step")<2) notices.add("Сигнал общего эфира погас");
            else if (job!=null && deadlinePassed(run.getLong("until"),now))
                notices.add(miss(next,Shop.Station.valueOf(job.trader()),job.title(),missed));
            else notices.add("Контракт больше недоступен");
        }
        if (training) {
            var stage=Delivery.stage(current);
            Delivery.restart(next);
            notices.add(miss(next,Shop.Station.valueOf(stage.owner()),"Поручение",missed));
        }
        if (personal) {
            var episode=trust.episode();
            TrustStory.restart(next,episode);
            notices.add(miss(next,Shop.Station.valueOf(episode.from()),episode.title(),missed));
        }
        String notice=notices.get(0);
        if (next.getBoolean(PortStore.DEBT) && !current.getBoolean(PortStore.DEBT)) notice+=" • Долг Бодяну $30";
        if (notices.size()>1) notice+=" • ещё "+(notices.size()-1);
        if (!save(p,next,plan,PlayerWallet.balance(p),notice,missed,null)) {
            session.retryExpiryAt=System.currentTimeMillis()+EXPIRY_RETRY_MS;
            return Settlement.SAVE_FAILED;
        }
        session.retryExpiryAt=0;
        return Settlement.SAVED;
    }

    private static String miss(CompoundTag journal,Shop.Station trader,String title,List<Shop.Station> missed) {
        missed.add(trader);
        return title+" • срок истёк"+penalty(journal,trader,EXPIRED_REPUTATION);
    }

    static Point location(String key) {
        if (key.equals("HILL") || key.equals("MARKET") || key.equals("MEDICAL")) {
            var pos = Shop.Station.valueOf(key).position();
            return new Point(pos.getX(),pos.getZ(),4);
        }
        return book.points().get(key.toLowerCase(Locale.ROOT));
    }

    private static Card card(ServerPlayer p, CompoundTag journal, Job job, boolean done, boolean running, long now) {
        var run = running ? journal.getCompound("active").getCompound(job.id()) : new CompoundTag();
        int index = done ? job.steps().size() : run.getInt("step");
        var current = running?objective(job,run,index):job.step(index);
        int count = current != null && current.delivery() ? delivery(p,current,null,run) : run.getInt("count");
        boolean ready = running && (current == null || current.delivery() && count >= current.count())
                && consumeCargo(p,run,null) && (!run.hasUUID(PortStore.KEY) || PortStore.card(p,run)>=0);
        boolean pharmacy=job.id().equals("pharmacy");
        if (ready && pharmacy && run.hasUUID(DocRules.KEY)) ready=DocJobs.handIn(p,run,null);
        var stocks=running && job.id().equals("stocks") ? StockBatch.state(p.serverLevel(),run) : null;
        if (stocks==StockBatch.State.INTERRUPTED) ready=true;
        if (stocks==StockBatch.State.VERIFYING) ready=false;
        var status = done ? Status.DONE : ready ? Status.READY : running ? Status.ACTIVE : Status.OFFER;
        var lines = new ArrayList<String>();
        for (Step step : job.steps()) {
            String suffix = step.count() > 1 ? " ×" + step.count() : "";
            if (current == step && running && (step.delivery() || step.count()>1))
                suffix = "  " + count + "/" + step.count();
            lines.add((step.kind()==Kind.VISIT?"Shift + ПКМ пустой рукой • ":"")+step.text()+suffix);
        }
        Point pin = null;
        if (ready) pin = location(job.trader());
        else if (current != null) pin = switch (current.kind()) {
            case VISIT -> book.points().get(current.target());
            case TALK, HAND -> location(current.target());
            case OPEN, ZONE -> book.points().get(current.target().toLowerCase(Locale.ROOT));
            case BUY -> location("MEDICAL");
            case NIGHT -> location("PIER");
            default -> null;
        };
        if (portJob(job)) pin=null;
        String reward = "$" + job.dollars() + "   +" + job.reputation() + " реп.";
        if (ContractBook.FIELD.contains(job.id())) {
            if (running && !ready) pin=FieldWork.pin(job,run,lines);
            if (!running && !done && ContractBook.fee(job.id())>0) reward+=" • вход $"+ContractBook.fee(job.id());
            if (done && journal.getBoolean("kept_"+job.id())) reward="Вскрыт • без выплаты";
        }
        if (job.reward() != null) {
            var item = ForgeRegistries.ITEMS.getValue(ResourceLocation.tryParse(job.reward()));
            if (item != null) reward += "   " + switch (job.reward()) {
                case "utopia:canned_salo" -> "Консервы";
                case "utopia:energy_drink" -> "Энергетик";
                case "utopia:master_key" -> "Ключ";
                default -> item.getDescription().getString();
            } + " ×" + job.amount();
        }
        var bonus=foodBonus(p,job,now);
        if (bonus!=null && !(done && journal.getBoolean("kept_"+job.id()))) reward+=" • "+bonus.title;
        if (running && DocRules.courier(job.id())) {
            if (!run.hasUUID(DocRules.KEY)) {
                lines.set(0,"Прежний заказ • принеси найденные медикаменты без встречи с курьером");
            } else if (index==0) pin=DocJobs.pin(run,lines);
            else if (!ready) lines.set(0,"Верни недостающий товар из посылки");
        }
        if (pharmacy) {
            reward=done?journal.getString("pharmacyOutcome"):"$10–50 • +4–20 реп.";
            if (running && index==1 && !run.hasUUID(DocRules.KEY)) {
                lines.set(0,"Прежний заказ • найденная марля "+count+"/3");
                reward="$25 • +10 реп.";
            } else if (!done) {
                if (!ready) pin=new Point(-159,-325,46);
                if (running && index==1) {
                    var earned=DocJobs.result(run);
                    reward="$"+earned.dollars()+" • +"+earned.reputation()+" реп.";
                    lines.set(0,"Ящиков собрано: "+count+(ready?" • продолжить поиск или сдать Доку":" • верни недостающие лекарства"));
                }
            }
        }
        if (job.id().equals("stocks")) {
            if (done && journal.contains("stocksOutcome")) reward=journal.getString("stocksOutcome");
            else if (!done && !(ready && !run.contains("batch"))) reward="До $50 и +20 реп. • возможен штраф";
            if (stocks==StockBatch.State.VERIFYING) lines.set(0,"Проверяем партию в Порту");
            else if (running && run.contains("batch")) {
                int total=run.getLongArray("batch").length;
                int seen=StockBatch.seen(run).cardinality();
                boolean interrupted=stocks==StockBatch.State.INTERRUPTED;
                var earned=seen>0?BodyanRules.report(seen,total):null;
                if (interrupted && (earned==null || earned.reputation()<0)) reward="Без выплаты и штрафа";
                else if (earned!=null) reward="$"+earned.dollars()+" • "+(earned.reputation()>0?"+":"")
                        +earned.reputation()+" реп."+(earned.gift()?" • "+SupplyRules.Bonus.BAR.title:"");
                lines.set(0,"Посчитано "+seen+"/"+total+(interrupted?" • часть партии недоступна, можно закрыть без штрафа"
                        :" • Shift + ПКМ пустой рукой"+(seen>0?" или сдать Бодяну":"")));
            }
            if (!ready && !done) pin=new Point(120,214,51);
        }
        if (job.id().equals("quiet")) {
            if (done && journal.contains("quietOutcome")) reward=journal.getString("quietOutcome");
            if (!ready && !done) pin=new Point(43,-322,33);
            if (ready) lines.set(0,BodyanJobs.objective(run));
        }
        if (job.oneLife()) reward += "   • одна жизнь";
        if (!running && !done) reward+="   • "+job.duration()+" мин";
        long end=done?0:running?run.getLong("until"):rotationEnd(rotationAt(now));
        if (job.id().equals(FieldWork.EVENT) && running && !ready)
            end=Math.min(end,run.getLong("event")*FieldWork.HOUR+FieldWork.WINDOW);
        if (reward.length() > 160) reward = reward.substring(0,159)+"…";
        String brief=job.brief();
        if (job.id().equals(Pressure.ID)) {
            if (!running && !done) lines.set(0,"");
            else if (running && !run.hasUUID(Pressure.KEY)) lines.set(0,"Принесите найденные энергетики  "+count+"/3");
            else if (running && !ready) {
                pin=new Point(175,-99,49);
                lines.set(0,"Прочитай записку и проверь четвёртый этаж");
            }
        }
        if (running && portJob(job) && current!=null) lines.set(0,current.text()+"  "+count+"/"+current.count());
        if (running && portJob(job) && !run.hasUUID(PortStore.KEY)) {
            // Pre-0.4.7 players never received a card and retain their original deadline.
            brief="Прежний заказ без аренды карты. Собери порох из городских ящиков и добычи NPC.";
            lines.set(0,"Принесите найденный порох  "+count+"/64");
        }
        return new Card(job.id(),ContractBook.TRADERS.indexOf(job.trader()),job.title(),brief,job.chapter(),status,
                index,lines,reward,end,job.id().equals(journal.getString("track")),
                pin == null ? 0 : pin.x(),pin == null ? 0 : pin.z(),pin == null ? 0 : pin.radius());
    }

    static void sync(ServerPlayer p, String message) { publish(p,message,true); }
    static void refresh(ServerPlayer p) { publish(p,"",false); }

    private static void publish(ServerPlayer p, String message, boolean force) {
        if (book == null || !sessions.containsKey(p.getUUID())) return;
        long started=Performance.Time.CONTRACT_BOARD.start();
        try { buildBoard(p,message,force); }
        finally { Performance.Time.CONTRACT_BOARD.end(started); }
    }

    private static void buildBoard(ServerPlayer p,String message,boolean force) {
        var session = session(p);
        var journal = PlayerWallet.journal(p);
        var active = journal.getCompound("active");
        long now = System.currentTimeMillis();
        var cards = new ArrayList<Card>();
        Delivery.cards(journal,cards);
        TrustTasks.cards(journal,cards);
        FieldWork.broadcast(cards,journal,now);
        for (Job job : book.jobs()) {
            if (job.story()) continue;
            boolean running = active.contains(job.id()) && !expired(job,active.getCompound(job.id()),now);
            boolean done = !running && completed(journal,job,session.period);
            if (running || done || offered(journal,job,session))
                cards.add(card(p,journal,job,done,running,now));
        }
        Performance.Snapshot.CONTRACTS.built();
        var reps = ContractBook.TRADERS.stream().map(t -> journal.getInt("rep_"+t)).toList();
        if (!force && cards.equals(session.last) && reps.equals(session.lastReps)) return;
        session.last = List.copyOf(cards);
        session.lastReps = reps;
        ContractNetwork.send(p,new Board(++session.revision,reps,session.last,message,now));
    }

    static boolean admin(ServerPlayer p, String id, boolean give) {
        var job = book.find(id);
        if (job == null || job.story() || !sessions.containsKey(p.getUUID())) return false;
        var journal = PlayerWallet.journal(p).copy();
        var active = journal.getCompound("active");
        var plan = new InventoryPlan(p.getInventory());
        if (give) {
            if (ContractBook.FIELD.contains(id)) return false;
            if (ContractBook.PARTNER.containsKey(id) && !offered(journal,job,session(p))) return false;
            if (FieldWork.contractCount(active) >= 3 || active.contains(id)
                    || completed(journal,job,rotationAt(System.currentTimeMillis()))) return false;
            if (!DocJobs.available(job)) return false;
            if (!accept(p,journal,job,System.currentTimeMillis())) return false;
            if (id.equals(Pressure.ID) && !Pressure.issue(p,journal,plan,true)) return false;
            if (portJob(job) && !PortStore.issue(p,journal,plan)) return false;
        } else {
            Pressure.takeNote(p,active.getCompound(id),plan);
            if (portJob(job)) {
                PortStore.returned(p,journal,plan,false);
                journal.remove(PortStore.DEBT);
            }
            consumeCargo(p,active.getCompound(id),plan);
            DocJobs.cancel(p,active.getCompound(id),plan);
            remove(journal,id);
            journal.remove("done_"+id);
        }
        boolean saved=commit(p,journal,plan,give ? "Выдано • "+job.title() : "Сброшено • "+job.title());
        if (saved && give && id.equals(Pressure.ID)) {
            p.sendSystemMessage(Component.literal("Бодян: "+Pressure.INTRO+"\n— Да, конечно, не вопрос.\n"+Pressure.REPLY));
        }
        if (saved && give && portJob(job) && PortStore.run(journal).getBoolean("bonus"))
            p.sendSystemMessage(Component.literal(PortStore.LINE));
        return saved;
    }

    static void reload(ContractBook next, List<ServerPlayer> players,Map<String,Delivery.Site> positions) {
        for (var p : players) {
            for (var id : PlayerWallet.journal(p).getCompound("active").getAllKeys()) {
                Job job = book.find(id);
                if (job == null || !job.equals(next.find(id)))
                    throw new IllegalArgumentException("Изменён действующий контракт " + id);
            }
        }
        book = next;
        sites=positions;
        sessions.values().forEach(s -> s.reserveUntil=0);
        sessions.values().forEach(s -> s.period = Long.MIN_VALUE);
        players.forEach(p -> sync(p,"Контракты обновлены"));
    }
}
