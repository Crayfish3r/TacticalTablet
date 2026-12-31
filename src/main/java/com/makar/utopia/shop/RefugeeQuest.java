package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.boundary.CityBoundaries;
import com.makar.utopia.boundary.Incidents;
import com.makar.utopia.boundary.RefugeeEncounter;
import com.makar.utopia.inventory.InventoryPlan;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.List;
import java.util.UUID;

/** Personal radio quest, independent of ContractBook rotation. Server thread only. */
@Mod.EventBusSubscriber(modid = Utopia.MOD_ID)
final class RefugeeQuest {
    static final String ID = RefugeeLoot.QUEST;
    static final String KEY = "RefugeeQuest054";
    static final long COOLDOWN = 3 * 60 * 60_000L;
    static final long DURATION = 45 * 60_000L;
    private static final long OFFER_DURATION = 120_000L, RETRY = 300_000L;
    private static final int RADIO_REVISION = ShopNetwork.REFUGEE_RADIO_REVISION;
    private static final long IDLE_POLL = 30_000L, RADIO_POLL = 15_000L;
    private static final long COMBAT_POLL = 500L, WRECK_POLL = 1_000L;
    private static final String TITLE = "Последний сигнал";
    private static final List<Conversation.Line> ENDING=List.of(
            new Conversation.Line("…","Держи. Это всё, что осталось... Странно, что не было «Капитана»."),
            new Conversation.Line("«Капитан»... б#я... [долгая пауза] кхм.........… залупа...","С корабля…........ сбежал........."));
    private static final String CALL = "Здарова, слушай тут произошла беда. Несколько человек решили сбежать из плена ОПГ Север, но их обстреляли. Они успели украсть с их склада вещи и отплыть от Причала... Сейчас за ними погоня, поможешь?";
    private static final String ACCEPT = "Последний сигнал по рации передали оттуда, а потом тишина... Что-то стряслось, нужно поспешить! Не подведи!";
    private static final String WRECK = "Похоже, они погибли... Забери всё ценное себе. Жетоны с именами из гробов принеси мне.";
    private static final List<String> LINES = List.of("Найди беженцев около Причала", "Засада! Убей всех!", "Обыщи обломки плота", "Принеси жетоны «Весло» и «Ветер» Доку");
    private static final java.util.Map<UUID,Long> nextAttempt = new java.util.HashMap<>();
    private static final java.util.Map<UUID,Poll> polls = new java.util.HashMap<>();
    private static final class Poll {
        long due, checked, refresh, lastSent, lastShown;
        int sent;
        UUID offer;
        String reason = "not checked";
        void bind(UUID id) {
            if (id.equals(offer)) return;
            offer=id; sent=0; lastSent=lastShown=0;
        }
    }
    private static Poll poll(ServerPlayer p) { return polls.computeIfAbsent(p.getUUID(),id->new Poll()); }
    private static long spread(UUID id) { return Math.floorMod(id.hashCode(),30_000); }
    private static void trace(ServerPlayer p,UUID attempt,String event) {
        Utopia.LOGGER.info("[LastSignal] player={} attempt={} {}",p.getGameProfile().getName(),attempt,event);
    }
    private static boolean lootChecked, lootAvailable;
    private static String lootFailure = "";
    private RefugeeQuest() {}

    static CompoundTag run(CompoundTag journal) { return journal.getCompound(KEY); }
    private static String phase(CompoundTag run) { return run.getString("phase"); }
    static boolean active(CompoundTag run) {
        return switch (phase(run)) { case "SEARCH", "AMBUSH", "WRECK" -> true; default -> false; };
    }
    static boolean busy(CompoundTag journal) { return active(run(journal)); }
    static boolean trackable(CompoundTag journal,String id) { return ID.equals(id) && active(run(journal)); }
    private static boolean idle(ServerPlayer p,CompoundTag j,long now) {
        return NewPlayerExperience.canStart(j) && j.getCompound("active").isEmpty() && !Delivery.stage(j).timed()
                && !TrustStory.state(j).running() && !Incidents.refugeeBusy(p.serverLevel())
                && FieldWork.event(now)==0 && !p.isCreative() && !p.isSpectator()
                && ContractBook.level(j.getInt("rep_MEDICAL"))>=1;
    }
    private static boolean freeMenu(ServerPlayer p) {
        return p.containerMenu==p.inventoryMenu && p.inventoryMenu.getCarried().isEmpty();
    }
    private static boolean lootAvailable() {
        if (!lootChecked) {
            lootChecked=true;
            try { RefugeeLoot.validateItems(); lootAvailable=true; }
            catch (RuntimeException ex) {
                lootFailure=String.valueOf(ex.getMessage());
                Utopia.LOGGER.error("Последний сигнал: quest loot unavailable",ex);
            }
        }
        return lootAvailable;
    }
    static void stop() { nextAttempt.clear(); polls.clear(); lootChecked=false; lootAvailable=false; lootFailure=""; }
    static void logout(ServerPlayer p) { nextAttempt.remove(p.getUUID()); polls.remove(p.getUUID()); }
    private static boolean commit(ServerPlayer p,CompoundTag j,String notice) {
        return TransactionService.progress(p,j,new InventoryPlan(p.getInventory()),notice).ok();
    }
    private static void retry(ServerPlayer p,long now) {
        nextAttempt.put(p.getUUID(),now+10_000);
        poll(p).due=now+10_000;
        poll(p).reason="save failed; retry in 10 s";
    }
    private static void say(ServerPlayer p,String text) { p.sendSystemMessage(Component.literal("Док: "+text)); }

    static void tick(ServerPlayer p,long now) {
        // Contracts calls this every 10 ticks. The cheap deadline gate runs before NBT/world access.
        // The caller already checks Contracts.eligible(p); retain this guard for direct callers.
        if (!Contracts.eligible(p)) return;
        var poll=poll(p);
        if (now<poll.due || now<nextAttempt.getOrDefault(p.getUUID(),0L)) return;
        var j=PlayerWallet.journal(p);
        var r=run(j);
        if (poll.checked==0 && !active(r) && !"CALL".equals(phase(r))) {
            poll.checked=now;
            poll.due=Math.max(now+spread(p.getUUID()),r.getLong("next"));
            poll.reason="initial stagger / cooldown";
            return;
        }
        poll.checked=now;
        if (active(r)) {
            poll.due=now+("WRECK".equals(phase(r))?WRECK_POLL:COMBAT_POLL);
            poll.reason="active: "+phase(r);
            var world=RefugeeWreck.get(p.serverLevel());
            if (!r.hasUUID(ContractAttempt.KEY) || now>=r.getLong("until") || !world.owns(p,r)) {
                end(p,now,"FAILED",0,"Последний сигнал • задание прекращено"); return;
            }
            if (!world.operational()) { end(p,now,"FAILED",0,"Последний сигнал • площадка недоступна"); return; }
            if (phase(r).equals("SEARCH") || phase(r).equals("AMBUSH")) {
                if (RefugeeEncounter.inside(p.getX(),p.getZ())) world.spawn(p);
                boolean near=world.highlight(p);
                int killed=world.killed;
                if (killed!=r.getInt("killed") || near && phase(r).equals("SEARCH")) {
                    var next=TransactionService.journal(p); var n=run(next);
                    n.putInt("killed",killed);
                    boolean ambush=phase(r).equals("SEARCH");
                    if (killed==RefugeeEncounter.ALL_KILLED) n.putString("phase","WRECK");
                    else n.putString("phase","AMBUSH");
                    if (!commit(p,next,killed==7?"Найди обломки плота":"Засада! Убей всех!")) { retry(p,now); return; }
                    if (ambush) ContractMechanics.hint(p,"Засада! Убей всех!");
                    if (killed==7) say(p,WRECK);
                }
            } else if (phase(r).equals("WRECK") && RefugeeEncounter.inside(p.getX(),p.getZ())) {
                if (!world.place(p.serverLevel())) { end(p,now,"FAILED",0,"Последний сигнал • место обломков заблокировано"); return; }
            }
            if (now>=poll.refresh) { poll.refresh=now+WRECK_POLL; Contracts.refresh(p); }
            return;
        }
        if (phase(r).equals("CALL")) {
            poll.reason="pending radio";
            poll.due=Math.min(now+RADIO_POLL,Math.max(now+1,r.getLong("offerUntil")));
            if (!r.hasUUID(ContractAttempt.KEY) || now>=r.getLong("offerUntil") || !idle(p,j,now)
                    || !RefugeeWreck.get(p.serverLevel()).free()) {
                var next=TransactionService.journal(p); var n=run(next);
                n.putString("phase","WAIT"); n.putLong("next",now+RETRY);
                if (!commit(p,next,"")) retry(p,now);
                else {
                    closeCall(p,r,"offer expired or no longer eligible");
                    poll.due=now+RETRY;
                    poll.reason="offer ended; retry delay";
                }
                return;
            }
            // Client can queue a call while another screen is open. Do not send into a server container.
            if (freeMenu(p)) sendCall(p,r,now);
            else poll.reason="pending radio; server container open";
            return;
        }
        poll.due=Math.max(now+IDLE_POLL,r.getLong("next"));
        if (now<r.getLong("next")) { poll.reason="cooldown"; return; }
        if (!idle(p,j,now)) { poll.reason="idle/rep/mode/event gate"; return; }
        if (!freeMenu(p)) { poll.reason="server container open"; return; }
        if (!RefugeeWreck.get(p.serverLevel()).free()) { poll.reason="site busy"; return; }
        if (!lootAvailable()) { poll.reason="loot invalid: "+lootFailure; return; }
        createOffer(p,now);
    }

    private static boolean createOffer(ServerPlayer p,long now) {
        if (!NewPlayerExperience.canStart(p)) return false;
        var next=TransactionService.journal(p);
        var offer=new CompoundTag();
        UUID id=ContractAttempt.ensure(offer);
        offer.putString("phase","CALL"); offer.putLong("offerUntil",now+OFFER_DURATION);
        next.put(KEY,offer);
        if (!commit(p,next,"Док на связи")) {
            trace(p,id,"OFFER_SAVE_FAILED"); retry(p,now); return false;
        }
        nextAttempt.remove(p.getUUID());
        poll(p).checked=now;
        trace(p,id,"OFFER_COMMITTED");
        FieldWork.sound(p,Utopia.NOTICE);
        sendCall(p,offer,now);
        return true;
    }

    private static void sendCall(ServerPlayer p,CompoundTag r,long now) {
        var status=poll(p);
        UUID id=r.getUUID(ContractAttempt.KEY);
        status.bind(id);
        status.due=Math.min(now+RADIO_POLL,r.getLong("offerUntil"));
        status.reason="pending radio";
        status.sent++; status.lastSent=now;
        ShopNetwork.sendStory(p,new Conversation.Page(id,RADIO_REVISION,"Док","Последний сигнал",CALL,
                List.of(new Conversation.Answer("Принять","",false),new Conversation.Answer("Отказать","",false)),true,Conversation.View.RADIO));
        trace(p,id,"SEND #"+status.sent+" shownAck="+(status.lastShown!=0));
    }

    private static void closeCall(ServerPlayer p,CompoundTag r,String reason) {
        if (!r.hasUUID(ContractAttempt.KEY)) return;
        UUID id=r.getUUID(ContractAttempt.KEY);
        // Empty answer list is reserved as a cancellation for this revision only.
        ShopNetwork.sendStory(p,new Conversation.Page(id,RADIO_REVISION,"Док","Последний сигнал","",
                List.of(),true,Conversation.View.RADIO));
        trace(p,id,"CLOSE "+reason);
    }

    /** true means this packet belongs to this radio channel, even if stale or rejected. */
    static boolean answer(ServerPlayer p,Conversation.Selection s) {
        if (s.revision()!=RADIO_REVISION) return false;
        long now=System.currentTimeMillis();
        var j=PlayerWallet.journal(p); var r=run(j);
        if (!phase(r).equals("CALL") || !ContractAttempt.matches(r,s.session()) || now>=r.getLong("offerUntil")) {
            // A stale or forged answer cannot mutate the journal. Avoid logging spam from invalid UUIDs.
            return true;
        }
        var status=poll(p);
        if (s.answer()==ShopNetwork.REFUGEE_RADIO_SHOWN) {
            if (!s.session().equals(status.offer) || status.sent==0) return true;
            if (status.lastShown==0) trace(p,s.session(),"CLIENT_SHOWN_ACK");
            status.lastShown=now;
            return true;
        }
        if (s.answer()<0 || s.answer()>1) return true;
        trace(p,s.session(),"ANSWER "+s.answer());
        if (!freeMenu(p) || !idle(p,j,now)) {
            trace(p,s.session(),"ANSWER_REJECTED menu/eligibility");
            status.due=now;
            return true;
        }
        var world=RefugeeWreck.get(p.serverLevel());
        if (!world.free()) {
            trace(p,s.session(),"ANSWER_REJECTED site busy");
            status.due=now;
            ContractMechanics.hint(p,"Поручение уже недоступно"); return true;
        }
        if (s.answer()==1) { end(p,now,"DECLINED",-30,"Док • поручение отклонено"); return true; }
        var next=TransactionService.journal(p); var n=run(next);
        n.putString("phase","SEARCH"); n.putLong("until",now+DURATION); n.putInt("killed",0);
        next.putString("track",ID);
        world.reserve(p.getUUID(),s.session(),now+DURATION);
        if (!commit(p,next,"Последний сигнал • метка в планшете")) {
            trace(p,s.session(),"ACCEPT_SAVE_FAILED"); world.beginCleanup(); retry(p,now); return true;
        }
        closeCall(p,r,"accepted");
        status.due=now; status.reason="accepted";
        say(p,ACCEPT); FieldWork.sound(p,Utopia.NOTICE);
        return true;
    }

    private static boolean end(ServerPlayer p,long now,String outcome,int delta,String notice) {
        var next=TransactionService.journal(p); var r=run(next);
        if (!active(r) && !phase(r).equals("CALL")) return false;
        boolean wasCall="CALL".equals(phase(r));
        var world=RefugeeWreck.get(p.serverLevel()); boolean owner=world.owns(p,r);
        if (owner) world.beginCleanup(); // stop interaction immediately, including if save fails
        if (delta!=0) TransactionService.reputation(next,"MEDICAL",delta);
        r.putString("phase",outcome); r.putLong("next",now+COOLDOWN);
        if (ID.equals(next.getString("track"))) next.remove("track");
        if (!commit(p,next,notice+(delta<0?" • −30 реп.":""))) { retry(p,now); return false; }
        if (wasCall) closeCall(p,r,outcome);
        poll(p).due=now+COOLDOWN; poll(p).reason=outcome;
        return true;
    }

    static void respawn(ServerPlayer p) {
        if (active(run(PlayerWallet.journal(p)))) {
            // Death event has already closed the lease; no new inventory write before vanilla death drops.
            end(p,System.currentTimeMillis(),"FAILED",0,"Последний сигнал • провалено: гибель игрока");
        }
    }

    static boolean request(ServerPlayer p,ContractNetwork.Request request,long revision,Shop.Station station) {
        if (!ID.equals(request.id())) return false;
        if (request.revision()!=revision) { Contracts.sync(p,""); return true; }
        var j=PlayerWallet.journal(p); var r=run(j); long now=System.currentTimeMillis();
        if (!active(r) || now>=r.getLong("until")) { Contracts.sync(p,""); return true; }
        if (request.action()==ContractNetwork.Action.TRACK) {
            var next=TransactionService.journal(p);
            ContractMechanics.toggleTracking(next,ID);
            commit(p,next,"");
        } else if (station==Shop.Station.MEDICAL && request.action()==ContractNetwork.Action.CLAIM) claim(p,now);
        else if (station==Shop.Station.MEDICAL && request.action()==ContractNetwork.Action.CANCEL)
            end(p,now,"FAILED",0,"Последний сигнал • отменено");
        return true;
    }

    private static int tagSlot(ServerPlayer p,String name,UUID attempt) {
        for (int i=0;i<36;i++) if (RefugeeLoot.matches(p.getInventory().getItem(i),name,p.getUUID(),attempt)) return i;
        return -1;
    }
    private static void claim(ServerPlayer p,long now) {
        var next=TransactionService.journal(p); var r=run(next);
        var world=RefugeeWreck.get(p.serverLevel());
        if (!(p.containerMenu instanceof ShopMenu menu) || !menu.stillValid(p) || menu.trader().shop()!=Shop.Station.MEDICAL
                || !phase(r).equals("WRECK") || r.getInt("killed")!=7 || now>=r.getLong("until") || !world.owns(p,r)
                || !world.operational() || !world.wreckReady() || !r.hasUUID(ContractAttempt.KEY)) return;
        var attempt=r.getUUID(ContractAttempt.KEY);
        int a=tagSlot(p,"Весло",attempt), b=tagSlot(p,"Ветер",attempt);
        if (a<0 || b<0 || a==b) { Contracts.error(p,"Принеси оба именных жетона"); return; }
        long balance=TransactionService.balance(p);
        if (balance>Long.MAX_VALUE-4000L) { Contracts.error(p,"Достигнут предел баланса"); return; }
        var plan=new InventoryPlan(p.getInventory());
        plan.set(a,ItemStack.EMPTY); plan.set(b,ItemStack.EMPTY);
        TransactionService.reputation(next,"MEDICAL",30);
        r.putString("phase","DONE"); r.putLong("next",now+COOLDOWN);
        if (ID.equals(next.getString("track"))) next.remove("track");
        if (TransactionService.progress(p,next,plan,balance+4000,"Последний сигнал • $40 • +30 реп.").ok()) {
            poll(p).due=now+COOLDOWN; poll(p).reason="DONE";
            world.beginCleanup(); menu.epilogue(Shop.Station.MEDICAL,ENDING); FieldWork.sound(p,Utopia.LARGE);
        }
    }

    static void cards(ServerPlayer p,CompoundTag j,List<ContractNetwork.Card> out,long now) {
        var r=run(j);
        if (!active(r) || now>=r.getLong("until")) return;
        int step=switch (phase(r)) { case "SEARCH" -> 0; case "AMBUSH" -> 1; default -> 2; };
        var lines=new java.util.ArrayList<>(LINES);
        lines.set(1,"Засада! Убей всех! • "+Integer.bitCount(r.getInt("killed")&7)+"/3");
        int count=0;
        if (step==2 && r.hasUUID(ContractAttempt.KEY)) {
            var attempt=r.getUUID(ContractAttempt.KEY);
            if (tagSlot(p,"Весло",attempt)>=0) count++;
            if (tagSlot(p,"Ветер",attempt)>=0) count++;
            if (count==2) step=3;
        }
        lines.set(3,LINES.get(3)+" • "+count+"/2");
        var point=step==3?Contracts.location("MEDICAL"):new ContractBook.Point(-121,-478,step<2?100:12);
        out.add(new ContractNetwork.Card(ID,1,TITLE,"Помоги беженцам из Причала. Найди след последнего сигнала.",0,
                step==3?ContractNetwork.Status.READY:ContractNetwork.Status.ACTIVE,step,List.copyOf(lines),"$40 • +30 реп.",
                r.getLong("until"),ID.equals(j.getString("track")),point.x(),point.z(),point.radius()));
    }

    static boolean combatOwner(ServerPlayer p,UUID attempt) {
        var r=run(PlayerWallet.journal(p));
        return (phase(r).equals("SEARCH") || phase(r).equals("AMBUSH")) && ContractAttempt.matches(r,attempt)
                && System.currentTimeMillis()<r.getLong("until") && RefugeeWreck.get(p.serverLevel()).owns(p,r)
                && RefugeeWreck.get(p.serverLevel()).operational();
    }
    private static Entity responsible(Entity e) { return e instanceof Projectile projectile?projectile.getOwner():e; }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void attack(LivingAttackEvent e) {
        if (!(e.getEntity().level() instanceof ServerLevel level) || !CityBoundaries.isLesetsk(level)) return;
        if (!e.getEntity().getPersistentData().hasUUID(RefugeeLoot.ATTEMPT_KEY)) return;
        var w=RefugeeWreck.get(level);
        if (!w.isNpc(e.getEntity())) return;
        var attacker=responsible(e.getSource().getEntity());
        if (attacker==null) attacker=responsible(e.getSource().getDirectEntity());
        if (!(attacker instanceof ServerPlayer p) || !PlayerOwners.matches(w.owner,p) || !combatOwner(p,w.attempt)) e.setCanceled(true);
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void death(LivingDeathEvent e) {
        if (!(e.getEntity().level() instanceof ServerLevel level) || !CityBoundaries.isLesetsk(level)) return;
        if (!(e.getEntity() instanceof ServerPlayer) && !e.getEntity().getPersistentData().hasUUID(RefugeeLoot.ATTEMPT_KEY)) return;
        var w=RefugeeWreck.get(level);
        if (w.free() || !w.operational()) return;
        if (e.getEntity() instanceof ServerPlayer p && PlayerOwners.matches(w.owner,p)) { w.beginCleanup(); return; }
        if (w.isNpc(e.getEntity())) {
            var attacker=responsible(e.getSource().getEntity());
            if (attacker==null) attacker=responsible(e.getSource().getDirectEntity());
            if (!(attacker instanceof ServerPlayer p) || !PlayerOwners.matches(w.owner,p) || !combatOwner(p,w.attempt)) {
                w.beginCleanup(); return;
            }
            w.recordDeath(e.getEntity());
        }
    }

    @SubscribeEvent
    public static void worldTick(TickEvent.LevelTickEvent e) {
        if (e.phase!=TickEvent.Phase.END || !(e.level instanceof ServerLevel level) || !CityBoundaries.isLesetsk(level)
                || level.getGameTime()%20!=0) return;
        var w=RefugeeWreck.get(level);
        if (!w.free() && System.currentTimeMillis()>=w.until) w.beginCleanup();
        w.maintenance(level);
    }

    // Operator-only diagnostics. No direct wallet edits.
    @SubscribeEvent
    public static void registerCommands(net.minecraftforge.event.RegisterCommandsEvent event) {
        var root=StaffAccess.root();
        root.then(net.minecraft.commands.Commands.literal("refugee").requires(StaffAccess::op2)
                .then(net.minecraft.commands.Commands.literal("status").executes(c->diagnostic(c.getSource(),false)))
                .then(net.minecraft.commands.Commands.literal("call").requires(StaffAccess::op4).executes(c->diagnostic(c.getSource(),true))));
        event.getDispatcher().register(root);
    }

    private static int diagnostic(net.minecraft.commands.CommandSourceStack source,boolean call)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        if (!(call?StaffAccess.requireOp4(source):StaffAccess.requireOp2(source))) return 0;
        var p=source.getPlayerOrException();
        long now=System.currentTimeMillis();
        var j=PlayerWallet.journal(p);
        var r=run(j);
        var problems=new java.util.ArrayList<String>();
        boolean city=CityBoundaries.isLesetsk(p.serverLevel());
        if (!Contracts.eligible(p)) problems.add("Contracts.eligible=false (Лесецк, вход, живой игрок)");
        if (p.isCreative() || p.isSpectator()) problems.add("Режим Creative/Spectator");
        if (!NewPlayerExperience.canStart(j)) problems.add(NewPlayerExperience.LOCKED);
        int rep=j.getInt("rep_MEDICAL");
        if (ContractBook.level(rep)<1) problems.add("Репутация Дока: "+rep+"/100");
        var orders=j.getCompound("active");
        if (!orders.isEmpty()) problems.add("Активные заказы: "+orders.getAllKeys());
        var story=Delivery.stage(j);
        if (story.timed()) problems.add("Сюжетное поручение: "+story.name());
        var trust=TrustStory.state(j);
        if (trust.running()) problems.add("Репутационное поручение: "+trust.phase());
        if (Incidents.refugeeBusy(p.serverLevel())) problems.add("Глобальное происшествие активно");
        if (FieldWork.event(now)!=0) problems.add("Открытый радиоэфир активен");
        if (!freeMenu(p)) problems.add("Открыт контейнер или предмет на курсоре");
        if (city && !RefugeeWreck.get(p.serverLevel()).free()) problems.add("Площадка занята");
        if (active(r)) problems.add("Квест уже принят: "+phase(r));
        if (!lootAvailable()) problems.add("Проверка лута: "+lootFailure);
        long cooldown=Math.max(0L,r.getLong("next")-now);
        long retryMs=Math.max(0L,nextAttempt.getOrDefault(p.getUUID(),0L)-now);
        String state=phase(r).isEmpty()?"NONE":phase(r);
        source.sendSuccess(()->Component.literal("Последний сигнал | "+state
                +" | реп. Дока: "+rep+" | кулдаун: "+(cooldown+999)/1000+" сек."
                +" | пауза после ошибки: "+(retryMs+999)/1000+" сек."
                +" | сюжет: "+story.name()+" | лут: "+(lootAvailable?"OK":"FAIL")),false);
        var status=polls.get(p.getUUID());
        source.sendSuccess(()->Component.literal(status==null?"Планировщик: tick ещё не вызван":
                "Планировщик: "+status.reason+" | следующая проверка: "+Math.max(0,(status.due-now+999)/1000)+" сек."
                +" | последняя проверка: "+(status.checked==0?"нет":(now-status.checked)/1000+" сек. назад")
                +" | отправок: "+status.sent+" | ACK открытия: "+(status.lastShown==0?"НЕТ":"ДА")
                +" | последняя отправка: "+(status.lastSent==0?"нет":(now-status.lastSent)/1000+" сек. назад")
                +" | UUID: "+status.offer),false);
        if (!problems.isEmpty()) {
            for (String problem:problems) source.sendFailure(Component.literal(problem));
            return call?0:1;
        }
        if (!call) {
            source.sendSuccess(()->Component.literal(cooldown>0 || retryMs>0
                    ?"Условия выполнены, действует таймер":"Условия выполнены"),false);
            return 1;
        }
        if ("CALL".equals(phase(r)) && r.hasUUID(ContractAttempt.KEY) && now<r.getLong("offerUntil")) {
            nextAttempt.remove(p.getUUID());
            FieldWork.sound(p,Utopia.NOTICE);
            sendCall(p,r,now);
            return 1;
        }
        if (!createOffer(p,now)) {
            source.sendFailure(Component.literal("Не удалось сохранить предложение"));
            return 0;
        }
        return 1;
    }
}
