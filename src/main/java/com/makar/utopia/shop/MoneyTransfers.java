package com.makar.utopia.shop;

import com.makar.utopia.persistence.player.PaymentHistory;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.common.util.FakePlayer;

import java.io.IOException;
import java.util.*;

import static com.makar.utopia.shop.MoneyNetwork.*;
import static com.makar.utopia.shop.People.Result;

/** Server thread only. Requests reserve nothing. Only a current preview can enter the pair writer. */
final class MoneyTransfers {
    private static final Map<UUID,Map<UUID,Offer>> inbox=new HashMap<>();
    private static final Map<UUID,Intent> intents=new HashMap<>();
    private static final Map<UUID,Long> cooldown=new HashMap<>();
    private static final Map<UUID,UUID> sessions=new HashMap<>();
    private record Intent(Offer offer,UUID stream,UUID payerSession,UUID payeeSession,
                          long fromRevision,long toRevision,UUID request) {}
    private MoneyTransfers() {}

    private static UUID session(UUID player) { return sessions.computeIfAbsent(player,k->UUID.randomUUID()); }
    private static Mode mode(ServerPlayer player) {
        if(!PlayerWallet.jsonActive())return Mode.LEGACY;
        if(!Shop.PEOPLE_TRANSFERS.get())return Mode.DISABLED;
        if(player==null || player instanceof FakePlayer || player.isCreative() || player.isSpectator() || StaffMode.active(player)
                || !player.isAlive() || player.hasDisconnected() || !PersistenceRuntime.registered(player.getGameProfile())
                || player.server.getPlayerList().getPlayer(player.getUUID())!=player || !PlayerWallet.ready(player))
            return Mode.UNAVAILABLE;
        return Mode.ENABLED;
    }
    static boolean available(ServerPlayer player) { return mode(player)==Mode.ENABLED; }
    private static PeoplePrivacy policy(ServerPlayer p) { return PeoplePrivacy.read(p,PlayerWallet.journal(p)); }

    static Update snapshot(ServerPlayer p) {
        long now=System.currentTimeMillis();
        var mode=mode(p);
        if(mode!=Mode.LEGACY && PlayerWallet.ready(p))try {
            var profile=PlayerWallet.jsonSnapshot(p);
            var ids=PlayerWallet.identities();
            var history=new ArrayList<Receipt>();
            for(var row:PaymentHistory.read(profile)) {
                var name=ids.byName(row.peer()).nickname();
                if(!name.equals(row.peer()))throw new IOException("Payment identity mismatch");
                history.add(new Receipt(row.id(),row.time(),name.spelling(),row.incoming(),row.cents(),row.comment()));
            }
            var requests=new ArrayList<Offer>();
            if(mode==Mode.ENABLED)for(var offer:inbox.getOrDefault(p.getUUID(),Map.of()).values())
                if(validRequest(p,offer,now))requests.add(offer);
            return new Update(now,new View(mode,policy(p).payments(),List.copyOf(requests),List.copyOf(history)));
        } catch(IOException ex) {
            PlayerWallet.requireKnownOutcome(ex);
            PlayerWallet.reportFailure("Cannot verify personal payment history",ex);
            mode=Mode.UNAVAILABLE;
        }
        return new Update(now,new View(mode,People.Audience.NONE,List.of(),List.of()));
    }

    private static boolean validRequest(ServerPlayer payer,Offer offer,long now) {
        if(offer==null || offer.expires()<=now || !available(payer))return false;
        var requester=payer.server.getPlayerList().getPlayer(offer.peer());
        if(!available(requester))return false;
        var a=policy(payer);
        var b=policy(requester);
        return a.acceptsPayment(b) && b.acceptsPayment(a);
    }

    private static Result funds(ServerPlayer payer,ServerPlayer payee,long cents) {
        if(PlayerWallet.balance(payer)<cents)return Result.MONEY_FUNDS;
        if(PlayerWallet.balance(payee)>Long.MAX_VALUE-cents)return Result.MONEY_LIMIT;
        return Result.OK;
    }

    static Result act(ServerPlayer p,People.Request request) {
        var id=p.getUUID();
        if(!available(p))return Result.MONEY_OFF;
        var target=request.target();
        if(id.equals(target))return Result.INVALID;
        var other=p.server.getPlayerList().getPlayer(target);
        if(!available(other))return Result.OFFLINE;
        long now=System.currentTimeMillis();
        var mine=policy(p);
        var theirs=policy(other);
        if(mine.owner().equals(theirs.owner()) || mine.blocked(theirs))return Result.DENIED;
        var token=request.reference();
        var box=inbox.get(id);
        var ask=box!=null && token!=null?box.get(token):null;
        if(request.action()==People.Action.MONEY_DECLINE || request.action()==People.Action.MONEY_ACCEPT) {
            if(ask==null || !ask.peer().equals(target) || !validRequest(p,ask,now))return Result.MONEY_GONE;
            if(request.action()==People.Action.MONEY_DECLINE) {
                remove(id,token);
                People.syncMoney(p);
                return Result.OK;
            }
        }
        if(!theirs.acceptsPayment(mine))return Result.DENIED;
        if(request.action()==People.Action.MONEY_CONFIRM) {
            var intent=intents.remove(id);
            if(intent==null || !intent.stream.equals(request.stream()) || !intent.offer.token().equals(token)
                    || !intent.offer.peer().equals(target) || now>=intent.offer.expires()
                    || !intent.payerSession.equals(sessions.get(id)) || !intent.payeeSession.equals(sessions.get(target)))
                return Result.MONEY_GONE;
            var quote=intent.offer;
            if(intent.request!=null) {
                var source=box==null?null:box.get(intent.request);
                if(!validRequest(p,source,now) || !source.peer().equals(target) || source.cents()!=quote.cents()
                        || !source.comment().equals(quote.comment()))return Result.MONEY_GONE;
            }
            if(now<cooldown.getOrDefault(id,0L))return Result.SLOW;
            var check=funds(p,other,quote.cents());
            if(check!=Result.OK)return check;
            var result=TransactionService.payment(p,other,token,intent.fromRevision,intent.toRevision,
                    quote.cents(),quote.comment(),now);
            if(result==TransactionService.Result.PLAYER_WRITE_FAILED)return Result.MONEY_STORAGE;
            if(!result.ok())return result==TransactionService.Result.CONFLICT?Result.MONEY_GONE:Result.SAVE;
            cooldown.put(id,System.currentTimeMillis()+2000);
            if(intent.request!=null)remove(id,intent.request);
            People.paid(p,other);
            if(!People.silent(other))other.displayClientMessage(Component.translatable("people.utopia.money.received",
                    p.getGameProfile().getName(),Shop.dollars(quote.cents())),true);
            return Result.OK;
        }

        long amount=ask==null?request.cents():ask.cents();
        String text=ask==null?request.text().strip():ask.comment();
        if(!PaymentHistory.valid(amount,text))return Result.INVALID;
        if(request.action()==People.Action.MONEY_ASK) {
            if(!mine.acceptsPayment(theirs))return Result.DENIED;
            if(now<cooldown.getOrDefault(id,0L))return Result.SLOW;
            var requests=inbox.computeIfAbsent(target,k->new LinkedHashMap<>());
            requests.values().removeIf(o->now>=o.expires());
            if(requests.size()>=CAP || requests.values().stream().anyMatch(o->o.peer().equals(id)))return Result.MONEY_FULL;
            var offer=new Offer(UUID.randomUUID(),id,p.getGameProfile().getName(),amount,text,now+300_000);
            requests.put(offer.token(),offer);
            cooldown.put(id,now+2000);
            People.syncMoney(other);
            if(!People.silent(other))other.displayClientMessage(Component.translatable("people.utopia.money.requested",
                    offer.name(),Shop.dollars(amount)),true);
            return Result.OK;
        }
        if(request.action()!=People.Action.MONEY_PREVIEW && request.action()!=People.Action.MONEY_ACCEPT)return Result.INVALID;
        var check=funds(p,other,amount);
        if(check!=Result.OK)return check;
        try {
            var a=PlayerWallet.jsonSnapshot(p);
            var b=PlayerWallet.jsonSnapshot(other);
            var offer=new Offer(UUID.randomUUID(),target,b.username().spelling(),amount,text,
                    Math.min(now+45_000,ask==null?Long.MAX_VALUE:ask.expires()));
            intents.put(id,new Intent(offer,request.stream(),session(id),session(target),a.revision(),b.revision(),token));
            return Result.OK;
        } catch(IOException ex) {
            PlayerWallet.requireKnownOutcome(ex);
            PlayerWallet.reportFailure("Payment preview failed",ex);
            return Result.SAVE;
        }
    }

    static Offer quote(ServerPlayer p) { return intents.get(p.getUUID()).offer; }
    static void invalidate(UUID id) { intents.remove(id); }
    private static void remove(UUID id,UUID token) {
        var requests=inbox.get(id);
        if(requests!=null) {
            requests.remove(token);
            if(requests.isEmpty())inbox.remove(id);
        }
        var intent=intents.get(id);
        if(intent!=null && token.equals(intent.request))intents.remove(id);
    }

    static void changed(ServerPlayer p,boolean leaving) {
        var id=p.getUUID();
        if(leaving)sessions.remove(id);
        intents.entrySet().removeIf(e->e.getKey().equals(id) || e.getValue().offer.peer().equals(id));
        if(leaving)inbox.remove(id);
        for(var payer:List.copyOf(inbox.keySet())) {
            var player=p.server.getPlayerList().getPlayer(payer);
            var requests=inbox.get(payer);
            boolean changed=false;
            for(var o:List.copyOf(requests.values())) {
                if(!payer.equals(id) && !o.peer().equals(id))continue;
                if(leaving || !validRequest(player,o,System.currentTimeMillis())) {
                    remove(payer,o.token());
                    changed=true;
                }
            }
            if(changed && player!=null)People.syncMoney(player);
        }
    }

    static void expire(MinecraftServer server) {
        long now=System.currentTimeMillis();
        cooldown.values().removeIf(end->end<=now);
        intents.values().removeIf(intent->intent.offer.expires()<=now);
        for(var id:List.copyOf(inbox.keySet())) {
            var p=server.getPlayerList().getPlayer(id);
            boolean changed=false;
            for(var o:List.copyOf(inbox.get(id).values()))if(now>=o.expires() || !available(p)
                    || !available(server.getPlayerList().getPlayer(o.peer()))) {
                remove(id,o.token());
                changed=true;
            }
            if(changed && p!=null)People.syncMoney(p);
        }
    }

    static void clear() { inbox.clear();intents.clear();cooldown.clear();sessions.clear(); }
}
