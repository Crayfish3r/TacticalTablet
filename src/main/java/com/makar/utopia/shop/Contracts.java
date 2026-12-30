package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.Performance;
import com.makar.utopia.boundary.CityBoundaries;
import com.makar.utopia.inventory.InventoryPlan;
import com.makar.utopia.shop.ContractBook.*;
import com.makar.utopia.shop.ContractNetwork.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.event.server.ServerAboutToStartEvent;
import com.makar.utopia.persistence.player.LegacyWalletGuard;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.*;

import static com.makar.utopia.shop.ContractBook.*;
import static com.makar.utopia.shop.ContractItems.*;

/** The server owns offers, progression, inventory debits and payout. */
@Mod.EventBusSubscriber(modid = Utopia.MOD_ID)
public final class Contracts {
    static ContractBook book;
    static Map<String,Delivery.Site> sites=Map.of();
    private static final Map<UUID, Session> sessions = new HashMap<>();

    static final int CANCEL_REPUTATION=2;
    private static final int EXPIRED_REPUTATION=5;
    private static final String SCHEDULE="questSchedule045";
    private static final long EXPIRY_RETRY_MS=10_000;
    private static final long SAVE_NOTICE_MS=60_000;
    enum Settlement { UNCHANGED, SAVED, SAVE_FAILED }

    private static final class Session {
        final DocJobs doc=new DocJobs();
        long revision,attemptNumber;
        Map<String,Attempt> attempts=Map.of();
        long period = Long.MIN_VALUE;
        long retryExpiryAt;
        long retryPenaltyAt;
        long retryStocksAt;
        long retryAmbulanceAt;
        long stockVerificationUntil;
        long nextSaveNotice;
        long nextNpeHint;
        long portPaymentUntil;
        long reserveUntil;
        BlockPos portCrate;
        long openingUntil;
        BlockPos searchAt;
        String searchJob;
        UUID searchAttempt;
        int searchStep;
        int searchStart;
        List<Job> rotation = List.of();
        int lastRotationGaps;
        List<Card> last = List.of();
        List<Integer> lastReps = List.of();
        long nextRefresh=Long.MAX_VALUE;
        List<Long> nextOffers=List.of(), lastNextOffers=List.of();
    }

    private Contracts() {}

    // Before loading the legacy global stores. Do not initialize a competing NBT wallet
    // against a detached migration candidate or a partially activated world.
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void guardWalletWorld(ServerAboutToStartEvent e) {
        try { PersistenceRuntime.start(e.getServer()); }
        catch (java.io.IOException ex) { throw new IllegalStateException("Utopia persistence startup refused",ex); }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void cloneWallet(PlayerEvent.Clone e) {
        if (e.getOriginal() instanceof ServerPlayer original && e.getEntity() instanceof ServerPlayer replacement)
            PlayerWallet.replacePlayer(original,replacement);
    }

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
    public static void logistics(TickEvent.ServerTickEvent e) {
        if (e.phase==TickEvent.Phase.END && !PersistenceRuntime.poisoned()) { Market.logisticsTick(); Market.infoTick(); }
    }

    @SubscribeEvent
    public static void stop(ServerStoppedEvent e) {
        try {
            StoryRework.stop();
            Antennas.stop();
            Market.stop();
            FieldWork.clear();
            HillContracts.clear();
            RefugeeQuest.stop();
            sessions.clear();
            book = null;
        } finally { try { PlayerWallet.stop(); } finally { PersistenceRuntime.stopped(); } }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void logout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) {
            try {
                sessions.remove(p.getUUID());
                RefugeeQuest.logout(p);
                StoryRework.leave(p);
                FieldWork.leave(p);
                HillContracts.leave(p);
            } finally { PlayerWallet.logout(p); }
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void login(PlayerEvent.PlayerLoggedInEvent e) {
        if (e.getEntity() instanceof ServerPlayer p && !(p instanceof FakePlayer) && book != null && !StaffMode.active(p)) {
            long now=System.currentTimeMillis();
            boolean admitted=false;
            try {
                if (!PlayerWallet.login(p) || !Delivery.migrate(p) || !startSchedule(p,now)
                        || !FieldWork.migrate(p,now) || !ContractAttempt.migrate(p)) {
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
                admitted=true;
            } finally {
                if (!admitted && PlayerWallet.jsonActive()) {
                    sessions.remove(p.getUUID());
                    if(!PersistenceRuntime.poisoned())p.connection.disconnect(Component.literal("Utopia: профиль недоступен"));
                    PlayerWallet.logout(p);
                }
            }
        }
    }

    static boolean eligible(ServerPlayer p) {
        return book != null && sessions.containsKey(p.getUUID()) && p.isAlive() && !p.isSpectator() && !StaffMode.active(p)
                && PlayerWallet.jsonSessionReady(p) && CityBoundaries.isLesetsk(p.serverLevel());
    }

    static void npeHint(ServerPlayer p,String message) {
        var session=sessions.get(p.getUUID());
        long now=System.currentTimeMillis();
        if (session==null || now<session.nextNpeHint) return;
        session.nextNpeHint=now+2000;
        p.displayClientMessage(Component.literal(message),true);
    }

    private static boolean tablet(ServerPlayer p) {
        return People.viewing(p);
    }

    private static final String FLOW_COMPLETED="flowCompletedAt_";

    private static Session session(ServerPlayer p) { return sessions.get(p.getUUID()); }

    private static List<Job> projectOffers(ServerPlayer p,Session s,CompoundTag j,long now,int completedCount,boolean board) {
        long period=rotationAt(now),end=rotationEnd(period);
        // Transient locks hide a selected offer without promoting its runner-up.
        // Only a completed slot past its refill deadline leaves the draw.
        var active=j.getCompound("active");
        var advanced=new ArrayList<Job>();
        var allowed=new HashSet<Job>();
        var unavailable=new HashSet<Job>();
        var cooling=new TreeSet<Long>();
        var readyByJob=new HashMap<Job,Long>();
        var blockedTraders=new HashSet<String>();
        for (String trader:ContractBook.TRADERS) {
            var station=Shop.Station.valueOf(trader);
            if ((station==Shop.Station.HILL && PortStore.blocked(p)) || SupplyContracts.blocked(p,station))
                blockedTraders.add(trader);
        }
        for (Job job:book.jobs()) {
            if (job.story() || !poolEligible(j,job)) continue;
            allowed.add(job);
            if (completed(j,job,period)) {
                long ready=ContractFlow.readyAt(j.getLong(FLOW_COMPLETED+job.id()),now,end);
                readyByJob.put(job,ready);
                if (ready>now && ready<end) cooling.add(ready);
            } else if (!active.contains(job.id())) {
                if (blockedTraders.contains(job.trader()) || !offerAvailable(p,j,job,now)) unavailable.add(job);
                else if (board) {
                    var type=QuestType.of(job.id());
                    if (type==QuestType.RARE || type==QuestType.HARD) advanced.add(job);
                }
            }
        }
        var projections=new HashMap<Long,List<Job>>();
        java.util.function.LongFunction<List<Job>> project=at->projections.computeIfAbsent(at,when->
                book.rotation(p.getUUID(),period,completedCount,t->j.getInt("rep_"+t),allowed::contains,
                        job->readyByJob.getOrDefault(job,Long.MAX_VALUE)<=when)
                        .stream().filter(job->!unavailable.contains(job)).toList());
        s.period=period;
        s.rotation=project.apply(now);
        if (!board) return List.of();
        var next=new ArrayList<Long>();
        for (String trader:ContractBook.TRADERS) {
            java.util.function.Function<List<Job>,Set<String>> visible=jobs->{
                var ids=new HashSet<String>();
                for (Job job:jobs) if (trader.equals(job.trader()) && !active.contains(job.id())
                        && !readyByJob.containsKey(job)) ids.add(job.id());
                return ids;
            };
            next.add(ContractFlow.nextChange(now,end,cooling,visible.apply(s.rotation),
                    at->visible.apply(project.apply(at))));
        }
        s.nextOffers=List.copyOf(next);
        s.nextRefresh=next.stream().mapToLong(Long::longValue).min().orElse(end);
        return advanced;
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

    static int offerTier(CompoundTag journal,String trader) {
        return ContractOfferPolicy.tier(ContractOutcome.completed(journal),journal.getInt("rep_"+trader));
    }
    static boolean broadcastEligible(CompoundTag journal) {
        return NewPlayerExperience.canStart(journal);
    }
    private static boolean poolEligible(CompoundTag journal,Job j) {
        if (j.id().equals(AMBULANCE) || j.id().equals(FieldWork.EVENT) || j.id().equals(Pressure.ID) && !Pressure.enabled) return false;
        if (!DocJobs.available(j) || !HillContracts.available(j)) return false;
        if (j.id().equals("delivery_hill") && SupplyContracts.supports(j)) return true;
        return !ContractBook.PARTNER.containsKey(j.id()) || ContractBook.PARTNER.get(j.id()).equals(journal.getString("supplySide"))
                && (!j.id().equals("delivery_doc") || net.minecraftforge.fml.ModList.get().isLoaded("moderndamage"));
    }
    /** Read-only checks matching issue/accept; active and completed cards are handled separately. */
    private static boolean offerAvailable(ServerPlayer p,CompoundTag journal,Job job,long now) {
        if (job.id().equals("stocks") && !StockBatch.available(p.serverLevel())) return false;
        if (portJob(job)) {
            var lease=Market.port();
            if (journal.getBoolean(PortStore.DEBT) || lease!=null && lease.live(now)) return false;
        }
        if (job.id().equals(Pressure.ID)) {
            var pressure=Market.pressure();
            if (pressure!=null && pressure.live(now)) return false;
        }
        return SupplyContracts.offerAvailable(journal,job);
    }
    private static boolean offered(CompoundTag journal, Job j, Session session) {
        if (completed(journal,j,session.period)) return false;
        if (!j.story()) return poolEligible(journal,j) && session.rotation.contains(j);
        return book.jobs().stream().filter(other -> other.story() && other.chapter() < j.chapter())
                .allMatch(other -> completed(journal,other,session.period));
    }

    static boolean expired(Job j, CompoundTag run, long now) {
        return j == null || FieldWork.lost(j.id(),run,now) || deadlinePassed(run.getLong("until"),now)
                || run.getInt("step") < 0 || run.getInt("step") > SupplyContracts.stepCount(j,run);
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

    private static boolean validTarget(CompoundTag journal,long now) {
        var id=journal.getString("track");
        if (id.isEmpty()) return false;
        if (Delivery.trackable(journal,id)) return !Delivery.expired(journal,now);
        if (TrustTasks.trackable(journal,id)) return !TrustStory.expired(journal,now);
        if (RefugeeQuest.trackable(journal,id)) return now<RefugeeQuest.run(journal).getLong("until");
        if (FieldWork.canTrack(journal,id,now)) return true;
        var active=journal.getCompound("active");
        return active.contains(id) && !expired(book.find(id),active.getCompound(id),now);
    }

    private record Attempt(UUID identity,long number) {}

    private static CompoundTag attemptRun(CompoundTag journal,String id) {
        return RefugeeQuest.ID.equals(id)?RefugeeQuest.run(journal):journal.getCompound("active").getCompound(id);
    }

    private static int cancellationCost(String id,CompoundTag run) {
        return id.equals(FieldWork.EVENT) && run.getInt("step")<2 ? 0 : CANCEL_REPUTATION;
    }

    // Same removal plan as CANCEL. Preview never applies the plan or mutates a live journal.
    private static void cancellationItems(ServerPlayer p,Job job,CompoundTag journal,CompoundTag run,InventoryPlan plan) {
        if (portJob(job)) PortStore.returned(p,journal,plan,false);
        Pressure.takeNote(p,run,plan);
        consumeCargo(p,run,plan);
        DocJobs.cancel(p,run,plan);
    }

    private static String cancellation(ServerPlayer p,CompoundTag journal,String id) {
        if (RefugeeQuest.ID.equals(id))
            return "Без выплаты и штрафа. Повтор через "+RefugeeQuest.COOLDOWN/MINUTE+" мин.";
        var job=book.find(id);
        if (job==null || job.story()) return "";
        var run=attemptRun(journal,id);
        if (id.equals("stocks")) {
            var status=StockBatch.state(p.serverLevel(),run);
            if (status==StockBatch.State.VERIFYING) return "Партия проверяется. Пока отменить нельзя.";
            if (status==StockBatch.State.INTERRUPTED) return "Партия недоступна. Закрытие без выплаты и штрафа.";
        }
        int rep=journal.getInt("rep_"+job.trader());
        int loss=rep-DeliveryRules.reputation(rep,-cancellationCost(id,run));
        String text=loss>0?"Без выплаты. −"+loss+" реп.":"Без выплаты и штрафа.";
        if (fee(id)>0) text+=" Плата за частоту не возвращается.";
        if (run.hasUUID(PortStore.KEY) || run.hasUUID(Pressure.KEY) || run.hasUUID(CARGO) || run.hasUUID(DocRules.KEY)) {
            var plan=new InventoryPlan(p.getInventory());
            var copy=portJob(job)?journal.copy():journal;
            cancellationItems(p,job,copy,run,plan);
            var changes=plan.changes();
            if (!changes.isEmpty()) {
                String items=run.hasUUID(PortStore.KEY)?"карту Порта":run.hasUUID(Pressure.KEY)?"записку":
                        run.hasUUID(DocRules.KEY)?"предметы заказа":"груз";
                text+=" Заберут "+items+" (слотов: "+changes.size()+").";
            }
            if (portJob(job) && copy.getBoolean(PortStore.DEBT)) text+=" Долг за карту Порта.";
        }
        text+=SupplyContracts.cancellation(run,id);
        if (id.equals(AMBULANCE)) text+=" Повтор через "+AmbulanceQuest.COOLDOWN/MINUTE+" мин.";
        return text;
    }

    private static boolean cancellationCurrent(ServerPlayer p,Session s,Request request,CompoundTag journal) {
        var attempt=s.attempts.get(request.id());
        if (attempt==null || request.revision()!=s.revision
                || !ContractAttempt.matches(attemptRun(journal,request.id()),attempt.identity())) return false;
        for (var card:s.last) if (card.id().equals(request.id()) && card.attempt()==attempt.number())
            return !card.cancellation().isEmpty() && card.cancellation().equals(cancellation(p,journal,card.id()));
        return false;
    }

    static boolean accept(ServerPlayer p,CompoundTag journal, Job job, long now) {
        if (!NewPlayerExperience.canStart(journal)) return false;
        var active = journal.getCompound("active");
        var run = new CompoundTag();
        ContractAttempt.ensure(run);
        HillContracts.start(job,run,now);
        run.putLong("until",now+MINUTE*job.duration());
        if (job.id().equals("quiet")) {
            run.putLong("acceptedPeriod",rotationAt(now));
            journal.remove("quietOutcome");
        }
        if (job.id().equals("stocks")) {
            if (!StockBatch.bind(p.serverLevel(),run,false)) return false;
            journal.remove("stocksOutcome");
        }
        if (ContractBook.FIELD.contains(job.id()) && !job.id().equals(FieldWork.EVENT)) {
            var route=FieldRules.route(java.util.concurrent.ThreadLocalRandom.current());
            run.putInt("roofIndex",route.start());
            run.putInt("cacheIndex",route.cache());
        }
        DocJobs.start(journal,job,run);
        active.put(job.id(),run);
        journal.put("active",active);
        if (!validTarget(journal,now)) journal.putString("track",job.id());
        return true;
    }

    static void error(ServerPlayer p, String message) {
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
        return TransactionService.progress(p,next,plan,balance,notice,missed,change,null).ok();
    }

    static void saveFailed(ServerPlayer p,TransactionService.Result result) {
        var session=sessions.get(p.getUUID());
        long now=System.currentTimeMillis();
        if (session!=null && now<session.nextSaveNotice) return;
        if (session!=null) session.nextSaveNotice=now+SAVE_NOTICE_MS;
        error(p,switch (result) {
            case CONFLICT -> "Состояние изменилось. Проверьте задание";
            case WALLET_UNAVAILABLE -> "Не удалось открыть кошелёк";
            default -> "Не удалось сохранить прогресс";
        });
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
        int updated=TransactionService.reputation(journal,trader.name(),-amount);
        return previous>updated?" • −"+(previous-updated)+" реп.":"";
    }

    static boolean commit(ServerPlayer p, CompoundTag next, InventoryPlan plan, String notice) {
        if (!PlayerWallet.initialize(p)) {
            error(p,"Не удалось открыть кошелёк");
            return false;
        }
        return TransactionService.progress(p,next,plan,notice).ok();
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
        if (request.action()==Action.CANCEL && !cancellationCurrent(p,s,request,journal)) {
            sync(p,"Условия изменились. Проверьте отмену ещё раз.");
            return;
        }
        if (RefugeeQuest.request(p,request,s.revision,station)) return;
        if (request.action()==Action.TRACK && request.revision()==s.revision &&
                (Delivery.trackable(journal,request.id()) || FieldWork.canTrack(journal,request.id(),now)
                        || TrustTasks.trackable(journal,request.id()))) {
            ContractMechanics.toggleTracking(journal,request.id());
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
            if (!NewPlayerExperience.canStart(journal)) { npeHint(p,NewPlayerExperience.LOCKED); return; }
            int completedCount=ContractOutcome.completed(journal);
            int tier=ContractOfferPolicy.tier(completedCount,journal.getInt("rep_"+job.trader()));
            if (s.period!=rotationAt(now) || active.contains(job.id())
                    || !ContractFlow.unlocked(QuestType.of(job.id()),tier)
                    || s.last.stream().noneMatch(c->c.id().equals(job.id()) && c.status()==Status.OFFER)) {
                sync(p,"");
                return;
            }
            projectOffers(p,s,journal,now,completedCount,false);
            if (!offered(journal,job,s)) {
                sync(p,"");
                return;
            }
            if (ContractMechanics.personalSlots(journal) >= 3) { error(p,"Уже взято три контракта"); return; }
            if (ContractBook.FIELD.contains(job.id()) && FieldWork.busy(active)) {
                error(p,"Сначала заверши текущий поиск груза"); return;
            }
            long fee=100L*ContractBook.fee(job.id());
            if (PlayerWallet.balance(p)<fee) { error(p,"Недостаточно денег за частоту"); return; }
            if (!DocJobs.available(job)) { error(p,"Для заказа нужны медикаменты Modern Damage Control"); return; }
            if (!HillContracts.available(job)) { error(p,"Контракт недоступен: проверьте Tactical NPC / TaCZ."); return; }
            if (!accept(p,journal,job,now)) {
                error(p,"Сейчас нет подтверждённой партии в Порту. Загляните позже.");
                return;
            }
            if (!SupplyContracts.issue(p,journal,job,plan,now)) return;
            if (job.id().equals(Pressure.ID) && !Pressure.issue(p,journal,plan,false)) return;
            if (portJob(job) && !PortStore.issue(p,journal,plan)) return;
            journal.remove("kept_"+job.id());
            if (local) advance(p,journal,plan,Kind.TALK,station.name(),1);
            if (save(p,journal,plan,PlayerWallet.balance(p)-fee,"Принят контракт «" + HillContracts.definition(job).title() + "»")) {
                if (HillContracts.supported(job) || SupplyContracts.supports(job)) HillContractBlocks.reconcile(p.serverLevel());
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
                if (job.id().equals("med_box") && SupplyContracts.medicalKeyOnCursor(p,run)) {
                    error(p,"Верните ключ Дока в инвентарь");return;
                }
                if (job.id().equals("stocks")) {
                    var state=StockBatch.state(p.serverLevel(),run);
                    if (state==StockBatch.State.VERIFYING) { error(p,"Партия ещё проверяется"); return; }
                    if (state==StockBatch.State.INTERRUPTED) { ContractSettlement.closeStocks(p,journal,now); return; }
                }
                cancellationItems(p,job,journal,run,plan);
                SupplyContracts.cancel(p,journal,job.id(),run,plan,false,false);
                ContractOutcome.CANCELLED.apply(journal,job.id(),now);
                int cost=cancellationCost(job.id(),run);
                var loss=cost==0?"":penalty(journal,Shop.Station.valueOf(job.trader()),cost);
                commit(p,journal,plan,"Контракт отменён"+loss);
            }
            case TRACK -> {
                ContractMechanics.toggleTracking(journal,job.id());
                commit(p,journal,plan,"");
            }
            case CLAIM -> {
                if (job.id().equals(AMBULANCE)) {
                    if (local && p.containerMenu instanceof ShopMenu menu) menu.ambulanceDelivery(p);
                    return;
                }
                if (run.hasUUID(Pressure.KEY)) {
                    if (local && p.containerMenu instanceof ShopMenu menu) menu.refreshConversation();
                    return;
                }
                if (local) ContractSettlement.claim(p,journal,job,run,plan,now);
            }
            default -> { }
        }
    }

    static void answerPressure(ServerPlayer p,String answer) {
        var journal=PlayerWallet.journal(p).copy();
        var run=Pressure.run(journal);
        var scene=Pressure.scene(run);
        var current=Market.pressure();
        if (!eligible(p) || !(p.containerMenu instanceof ShopMenu menu) || !menu.stillValid(p)
                || menu.trader().shop()!=Shop.Station.HILL || scene==null || !scene.options().get(0).id().equals(answer)
                || current==null || !current.id().equals(run.getUUID(Pressure.KEY)) || !PlayerOwners.matches(current.owner(),p)) return;
        var plan=new InventoryPlan(p.getInventory());
        if (answer.equals("pressure_yes")) {
            run.putBoolean("briefed",true);
            commit(p,journal,plan,"Прочитайте записку Бодяна");
        } else if (answer.equals("pressure_done") && run.getInt("step")==1) {
            ContractSettlement.claim(p,journal,book.find(Pressure.ID),run,plan,System.currentTimeMillis());
        }
    }

    static void recordCompletion(CompoundTag journal,String id,CompoundTag run,long now) {
        journal.putLong("done_"+id,id.equals(FieldWork.EVENT)?run.getLong("event"):rotationAt(now));
        var job=book==null?null:book.find(id);
        if (job!=null && !job.story() && !id.equals(FieldWork.EVENT) && !id.equals(AMBULANCE))
            journal.putLong(FLOW_COMPLETED+id,now);
    }

    public static void markFound(ItemStack stack) {
        if (!stack.isEmpty()) stack.getOrCreateTag().putBoolean(FOUND,true);
    }

    static boolean portJob(Job job) { return job.id().equals("junk") && job.trader().equals("HILL"); }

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
            if (expired(job,run,System.currentTimeMillis()) || HillContracts.reworked(run) || SupplyContracts.active(run)) continue;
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
                cargo.setHoverName(Component.literal("§6" + step.cargo()));
                if (!ContractItems.issue(plan,run,cargo)) {
                    if (p.tickCount % 40 == 0 || kind != Kind.ZONE)
                        p.displayClientMessage(Component.literal("Освободите место для груза"),true);
                    continue;
                }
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
        return purchase(p,trader,product,plan,balance,-1);
    }
    static boolean purchase(ServerPlayer p, Shop.Station trader, ShopCatalog.Product product, InventoryPlan plan, long balance,int expectedStock) {
        return purchase(p,trader,product,plan,balance,new Market.Change(trader,product,-product.quantity(),expectedStock,null,null,
                PlayerWallet.balance(p)-balance),product.quantity());
    }
    static boolean purchaseUsed(ServerPlayer p,Shop.Station trader,Market.UsedOffer offer,InventoryPlan plan,long balance) {
        int units=offer.lot().units();
        return purchase(p,trader,offer.product(),plan,balance,
                new Market.Change(trader,offer.product(),-units,offer.shelf(),null,offer.id(),offer.cents()),units);
    }
    private static boolean purchase(ServerPlayer p,Shop.Station trader,ShopCatalog.Product product,InventoryPlan plan,long balance,Market.Change trade,int units) {
        if (!eligible(p) || PlayerWallet.journal(p).getCompound("active").isEmpty())
            return TransactionService.commit(p,plan.changes(),balance,null,trade).ok();
        var journal = PlayerWallet.journal(p).copy();
        String message = advance(p,journal,plan,Kind.BUY,product.itemId().toString(),units);
        boolean ok = TransactionService.commit(p,plan.changes(),balance,journal,trade).ok();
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
        if (SupplyContracts.bound(p.getMainHandItem()) || ContractMechanics.use(p,e.getPos(),e.getFace())) {
            e.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
            e.setCanceled(true);
        }
    }

    @SubscribeEvent(priority=EventPriority.HIGH)
    public static void unpack(net.minecraftforge.event.entity.player.PlayerInteractEvent.RightClickItem e) {
        if (e.getHand()==net.minecraft.world.InteractionHand.MAIN_HAND && e.getEntity() instanceof ServerPlayer p
                && eligible(p) && (HillContracts.unpack(p) || p.getMainHandItem().is(QuestItem.STASH_PACKAGE.item()) && BodyanJobs.radio(p)
                || p.isShiftKeyDown() && p.getMainHandItem().is(Utopia.PACKAGE.get()) && FieldWork.open(p))) {
            e.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
            e.setCanceled(true);
        }
    }

    static void answerRadio(ServerPlayer p,Conversation.Selection selection) {
        if (StoryRework.radio(p,selection)) return;
        if (eligible(p) && selection.menu()==-1 && !RefugeeQuest.answer(p,selection)) BodyanJobs.answer(p,selection);
    }

    static boolean inspect(ServerPlayer p,BlockPos pos) {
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
            if (expired(job,run,System.currentTimeMillis()) || HillContracts.reworked(run) || SupplyContracts.active(run)) continue;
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
        var run=PlayerWallet.journal(p).getCompound("active").getCompound(id);
        search.searchAttempt=run.hasUUID(ContractAttempt.KEY)?run.getUUID(ContractAttempt.KEY):null;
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
        if ((!personal && (!ContractAttempt.matches(run,s.searchAttempt) || expired(job,run,now) || s.searchStep!=run.getInt("step")))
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
        StoryRework.leave(p);
        RefugeeQuest.respawn(p);
        session(p).doc.reset();
        session(p).reserveUntil=0;
        session(p).searchAt=null;
        HillContracts.leave(p);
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
            var step=HillContracts.reworked(run)||SupplyContracts.active(run)?null:job.step(run.getInt("step"));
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
        boolean rotated = session.period != rotationAt(now) || now>=session.nextRefresh;
        if (now>=session.retryPenaltyAt && !BodyanJobs.settlePenalty(p,now)) session.retryPenaltyAt=now+10000;
        if (now>=session.retryStocksAt && !BodyanJobs.migrateStocks(p,PlayerWallet.journal(p)))
            session.retryStocksAt=now+10000;
        if (settleExpired(p,now)==Settlement.SAVED) return;
        BodyanJobs.tick(p,now);
        FieldWork.tick(p,now);
        RefugeeQuest.tick(p,now);
        if (now>=session.retryAmbulanceAt && !AmbulanceQuest.tick(p,now)) session.retryAmbulanceAt=now+10000;
        search(p,sessions.get(p.getUUID()),now);
        HillContracts.tick(p,now);
        StoryRework.tick(p,now);
        if (p.tickCount%20==0) Waypoints.arrived(p);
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
                        ContractOutcome.FAILURE.apply(next,id,now);
                        message="Груз эфира утерян";
                        continue;
                    }
                    if (id.equals("quiet")) BodyanJobs.lost(run);
                    if (HillContracts.reworked(run)) HillContracts.discardCargo(p,run,plan);
                    reset(run,run.getInt("source"));
                    message = "Груз потерян • вернитесь к точке получения";
                }
            }
            String progress = advance(p,next,plan,Kind.ZONE,area,1);
            if (!progress.isEmpty()) message = progress;
            if (!message.isEmpty()) { commit(p,next,plan,message); return; }
        }
        if (rotated) sync(p,"");
        else if ((tablet(p) || p.containerMenu instanceof ShopMenu) && p.tickCount % 20 == 0)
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
        // The cursor is outside InventoryPlan. Do not mark the held key as lost;
        // expiry still forbids progress/claim while settlement waits for the real slot.
        if (overdue.contains("med_box") && SupplyContracts.medicalKeyOnCursor(p,active.getCompound("med_box")))
            overdue.remove("med_box");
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
            SupplyContracts.cancel(p,next,id,run,plan,true,false);
            var outcome=job!=null && deadlinePassed(run.getLong("until"),now)?ContractOutcome.EXPIRED:ContractOutcome.FAILURE;
            outcome.apply(next,id,now);
            if (id.equals("stocks") && StockBatch.state(p.serverLevel(),run)!=StockBatch.State.AVAILABLE)
                notices.add("Партия недоступна • заказ закрыт без штрафа");
            else if (id.equals(FieldWork.EVENT) && run.getInt("step")<2) notices.add("Сигнал общего эфира погас");
            else if (outcome==ContractOutcome.EXPIRED)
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

    static void sync(ServerPlayer p, String message) { publish(p,message,true); StoryRework.sync(p,false); }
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
        long now=System.currentTimeMillis();
        int completedCount=ContractOutcome.completed(journal);
        var advanced=projectOffers(p,session,journal,now,completedCount,true);
        var cards = new ArrayList<Card>();
        Delivery.cards(journal,cards);
        StoryRework.guideCards(p,journal,cards);
        TrustTasks.cards(journal,cards);
        FieldWork.broadcast(cards,journal,now);
        RefugeeQuest.cards(p,journal,cards,now);
        boolean unlocked=NewPlayerExperience.canStart(journal);
        for (Job job : book.jobs()) {
            if (job.story()) continue;
            boolean running = active.contains(job.id()) && !expired(job,active.getCompound(job.id()),now);
            boolean done = !running && completed(journal,job,session.period);
            if (running || done || unlocked && offered(journal,job,session))
                cards.add(ContractCards.card(p,journal,job,done,running,now));
        }
        int represented=0, eligible=0, offered=0;
        if (unlocked) for (Job job:advanced) {
            var type=QuestType.of(job.id());
            int bit=ContractNetwork.categoryBit(TRADERS.indexOf(job.trader()),type);
            int rep=journal.getInt("rep_"+job.trader());
            if (ContractFlow.unlocked(type,ContractOfferPolicy.tier(completedCount,rep))) {
                eligible|=bit;
                if (session.rotation.contains(job)) offered|=bit;
            } else if ((represented&bit)==0) {
                cards.add(ContractCards.locked(p,job,completedCount,rep,now));
                represented|=bit;
            }
        }
        int rotationGaps=eligible & ~offered;
        var attempts=new HashMap<String,Attempt>();
        for (int i=0;i<cards.size();i++) {
            var card=cards.get(i);
            if (card.status()!=Status.ACTIVE && card.status()!=Status.READY) continue;
            var run=attemptRun(journal,card.id());
            if (!run.hasUUID(ContractAttempt.KEY)) continue;
            var identity=run.getUUID(ContractAttempt.KEY);
            var attempt=session.attempts.get(card.id());
            if (attempt==null || !identity.equals(attempt.identity())) attempt=new Attempt(identity,++session.attemptNumber);
            attempts.put(card.id(),attempt);
            cards.set(i,card.withAttempt(attempt.number(),cancellation(p,journal,card.id())));
        }
        session.attempts=attempts;
        Performance.Snapshot.CONTRACTS.built();
        var reps = ContractBook.TRADERS.stream().map(t -> journal.getInt("rep_"+t)).toList();
        if (!force && cards.equals(session.last) && reps.equals(session.lastReps)
                && session.nextOffers.equals(session.lastNextOffers) && rotationGaps==session.lastRotationGaps) return;
        session.last = List.copyOf(cards);
        session.lastReps = reps;
        session.lastNextOffers=session.nextOffers;
        session.lastRotationGaps=rotationGaps;
        ContractNetwork.send(p,new Board(++session.revision,reps,session.last,message,now,session.nextOffers,rotationGaps));
    }

    static boolean admin(ServerPlayer p, String id, boolean give) {
        var job = book.find(id);
        if (job == null || job.story() || !sessions.containsKey(p.getUUID())) return false;
        var journal = PlayerWallet.journal(p).copy();
        var active = journal.getCompound("active");
        var plan = new InventoryPlan(p.getInventory());
        if (give) {
            if (ContractBook.FIELD.contains(id) || id.equals(AMBULANCE)) return false;
            if (ContractBook.PARTNER.containsKey(id) && !poolEligible(journal,job)) return false;
            if (ContractMechanics.personalSlots(journal) >= 3 || active.contains(id)
                    || completed(journal,job,rotationAt(System.currentTimeMillis()))) return false;
            if (!DocJobs.available(job) || !HillContracts.available(job)) return false;
            if (!accept(p,journal,job,System.currentTimeMillis())) return false;
            if (!SupplyContracts.issue(p,journal,job,plan,System.currentTimeMillis())) return false;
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
            SupplyContracts.cancel(p,journal,id,active.getCompound(id),plan,false,true);
            remove(journal,id);
            journal.remove("done_"+id);
            journal.remove(FLOW_COMPLETED+id);
        }
        boolean saved=commit(p,journal,plan,give ? "Выдано • "+HillContracts.definition(job).title() : "Сброшено • "+job.title());
        if (saved && (HillContracts.supported(job) || SupplyContracts.supports(job))) HillContractBlocks.reconcile(p.serverLevel());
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
