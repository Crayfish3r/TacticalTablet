package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.boundary.CityBoundaries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraftforge.common.util.FakePlayer;

import java.util.*;

import static com.makar.utopia.shop.People.Result;
import static com.makar.utopia.shop.SosNetwork.*;

/** Server-thread only. Calls and response lists never enter the journal. */
final class EmergencySos {
    private static final String READY="peopleSosReadyAt";
    private static final long LIFETIME=300_000L, COOLDOWN=600_000L;
    private static final Map<UUID,Call> active=new LinkedHashMap<>();
    private static final Map<UUID,Long> alerts=new HashMap<>();
    private EmergencySos() {}

    private static final class Call {
        final UUID token=UUID.randomUUID(),owner;
        final String name,comment,dimension;
        final Draft draft;
        final int x,y,z;
        final long expires;
        // Exact access can only shrink after publication. An answer never grants it.
        final Set<UUID> exact=new HashSet<>(),declined=new HashSet<>();
        final Map<UUID,String> responders=new LinkedHashMap<>();

        Call(ServerPlayer p,Draft draft,String comment,long now) {
            owner=p.getUUID();
            name=p.getGameProfile().getName();
            this.draft=draft;
            this.comment=comment;
            dimension=p.level().dimension().location().toString();
            x=p.getBlockX();
            y=p.getBlockY();
            z=p.getBlockZ();
            expires=now+LIFETIME;
        }

        boolean visible(Member author,Member viewer) {
            if (author==null || viewer==null || !dimension.equals(author.dimension) || !dimension.equals(viewer.dimension)
                    || draft.everyone() && author.state.access()!=Access.PUBLIC) return false;
            if (owner.equals(viewer.id)) return true;
            if (declined.contains(viewer.id) || author.privacy.blocked(viewer.privacy)) return false;
            boolean friends=author.privacy.friendsWith(viewer.privacy);
            return (draft.everyone() || friends) && switch (viewer.state.incoming()) {
                case ALL -> true;
                case FRIENDS -> friends;
                case NONE -> false;
            };
        }

        boolean precise(Member author,Member viewer) {
            return author.privacy.coordinates() && author.privacy.sharesWith(viewer.privacy);
        }

        Card project(Member author,Member viewer,long now) {
            if (now>=expires || !visible(author,viewer)) return null;
            boolean own=owner.equals(viewer.id);
            boolean point=own || exact.contains(viewer.id) && precise(author,viewer);
            return new Card(token,owner,name,draft.reason(),draft.everyone(),comment,expires,
                    point?x:center(x),point?z:center(z),point?OptionalInt.of(y):OptionalInt.empty(),
                    responders.containsKey(viewer.id),own?List.copyOf(responders.values()):List.of());
        }
    }

    private static int center(int coordinate) {
        return Math.floorDiv(coordinate,CELL)*CELL+CELL/2;
    }

    static boolean eligible(ServerPlayer p) {
        return p!=null && !(p instanceof FakePlayer) && !p.isCreative() && Contracts.eligible(p)
                && CityBoundaries.inLesetsk(p) && PlayerWallet.ready(p);
    }

    private static long cooldown(CompoundTag journal) {
        if (journal.contains(READY) && !journal.contains(READY,Tag.TAG_LONG)) return Long.MAX_VALUE;
        return journal.getLong(READY);
    }

    private record Member(UUID id,String dimension,PeoplePrivacy privacy,State state) {}

    /** One read per participant per dispatch, including named-mode defensive journal copies. */
    static final class Sources {
        final MinecraftServer server;
        final long now=System.currentTimeMillis();
        private final Map<UUID,Member> members=new HashMap<>();

        Sources(MinecraftServer server) { this.server=server; }
        Member get(UUID id) {
            if (!members.containsKey(id)) {
                var player=server.getPlayerList().getPlayer(id);
                Member member=null;
                if (eligible(player)) {
                    var journal=PlayerWallet.journal(player);
                    var privacy=PeoplePrivacy.read(player,journal);
                    var access=NewPlayerExperience.canStart(journal)?Access.PUBLIC:Access.FRIENDS;
                    member=new Member(id,player.level().dimension().location().toString(),privacy,
                            new State(access,privacy.calls(),cooldown(journal)));
                }
                members.put(id,member);
            }
            return members.get(id);
        }
    }

    /** One per roster subscription. Removals can only reference previously delivered tokens. */
    static final class Feed {
        private Map<UUID,Card> sent=Map.of();
        private State state;

        Update update(ServerPlayer player,Sources sources,boolean full) {
            var viewer=sources.get(player.getUUID());
            State next=viewer==null?new State(Access.UNAVAILABLE,People.Audience.NONE,0):viewer.state;
            var cards=new LinkedHashMap<UUID,Card>();
            var changed=new ArrayList<Card>();
            if (viewer!=null) for (var call:active.values()) {
                var card=call.project(sources.get(call.owner),viewer,sources.now);
                if (card==null) continue;
                cards.put(card.token(),card);
                if (full || !card.equals(sent.get(card.token()))) changed.add(card);
            }
            List<UUID> removed=full?List.of():sent.keySet().stream().filter(token->!cards.containsKey(token)).toList();
            if (!full && next.equals(state) && changed.isEmpty() && removed.isEmpty()) return null;
            state=next;
            sent=cards;
            return new Update(sources.now,state,List.copyOf(changed),removed);
        }

        boolean shown(UUID token) { return sent.containsKey(token); }
    }

    static Result send(ServerPlayer p,Draft draft,String comment) {
        if (!eligible(p)) return Result.SOS_ZONE;
        if (draft==null || comment.length()>80 || comment.chars().anyMatch(c->Character.isISOControl(c) || c==167))
            return Result.INVALID;
        if (draft.everyone() && !NewPlayerExperience.canStart(p)) return Result.SOS_TRAINING;
        long now=System.currentTimeMillis();
        var previous=active.get(p.getUUID());
        if (previous!=null && previous.expires>now) return Result.SOS_ACTIVE;
        if (cooldown(PlayerWallet.journal(p))>now) return Result.SOS_WAIT;
        if (active.size()>=People.LIMIT) return Result.SOS_BUSY;
        if (!PlayerWallet.initialize(p)) return Result.SAVE;
        var journal=TransactionService.journal(p);
        var call=new Call(p,draft,comment.strip(),now);
        journal.putLong(READY,now+COOLDOWN);
        if (!PlayerWallet.commit(p,Map.of(),PlayerWallet.balance(p),journal)) return Result.SAVE;

        active.put(call.owner,call);
        var sources=new Sources(p.server);
        var author=sources.get(call.owner);
        for (var recipient:p.server.getPlayerList().getPlayers()) {
            if (recipient==p) continue;
            var id=recipient.getUUID();
            var viewer=sources.get(id);
            if (!call.visible(author,viewer)) continue;
            if (call.precise(author,viewer)) call.exact.add(id);
            if (People.silent(recipient) || now<alerts.getOrDefault(id,0L)) continue;
            alerts.put(id,now+5000);
            var reason=Component.translatable("people.utopia.sos.reason."+draft.reason().name().toLowerCase(Locale.ROOT));
            recipient.displayClientMessage(Component.translatable("people.utopia.sos.alert",call.name,reason),true);
            recipient.playNotifySound(Utopia.BEEP.get(),SoundSource.PLAYERS,0.35f,0.8f);
        }
        People.syncSos(sources);
        return Result.OK;
    }

    static Result decide(ServerPlayer p,People.Request request,Feed feed) {
        var call=active.get(request.target());
        if (call==null || !call.token.equals(request.reference()) || !feed.shown(call.token)) return Result.SOS_GONE;
        var sources=new Sources(p.server);
        var id=p.getUUID();
        if (sources.now>=call.expires || !call.visible(sources.get(call.owner),sources.get(id))) {
            reconcile(sources);
            return Result.SOS_GONE;
        }
        if (request.action()==People.Action.SOS_END) {
            if (!call.owner.equals(id)) return Result.DENIED;
            active.remove(id);
        } else {
            if (call.owner.equals(id)) return Result.INVALID;
            if (request.action()==People.Action.SOS_RESPOND) {
                if (call.responders.containsKey(id)) return Result.OK;
                if (call.responders.size()>=HELPERS) return Result.SOS_FULL;
                call.responders.put(id,p.getGameProfile().getName());
            } else if (request.action()==People.Action.SOS_DECLINE) {
                call.responders.remove(id);
                call.exact.remove(id);
                call.declined.add(id);
            } else return Result.INVALID;
        }
        People.syncSos(sources);
        return Result.OK;
    }

    /** Contact, block or setting changes must also revoke grants for closed tablets. */
    static void reconcile(Sources sources) {
        for (var it=active.values().iterator();it.hasNext();) {
            var call=it.next();
            var author=sources.get(call.owner);
            if (sources.now>=call.expires || !call.visible(author,author)) {
                it.remove();
                continue;
            }
            call.exact.removeIf(id->{
                var viewer=sources.get(id);
                return !call.visible(author,viewer) || !call.precise(author,viewer);
            });
            call.responders.keySet().removeIf(id->!call.visible(author,sources.get(id)));
        }
        People.syncSos(sources);
    }

    static void changed(ServerPlayer p) {
        if (!active.isEmpty()) reconcile(new Sources(p.server));
    }

    static void leave(ServerPlayer p) {
        UUID id=p.getUUID();
        alerts.remove(id);
        boolean removed=active.remove(id)!=null;
        if (active.isEmpty() && !removed) return;
        for (var call:active.values()) {
            call.responders.remove(id);
            call.exact.remove(id);
        }
        var sources=new Sources(p.server);
        sources.members.put(id,null);
        People.syncSos(sources);
    }

    static void sweep(MinecraftServer server) {
        if (active.isEmpty()) return;
        // Check the bounded author list once per second. Contacts, privacy and departures
        // trigger immediate reconciliation. Refresh unchanged audiences only every five seconds.
        long now=System.currentTimeMillis();
        if (server.getTickCount()%100!=0) {
            boolean changed=false;
            for (var call:active.values()) {
                if (now>=call.expires || !eligible(server.getPlayerList().getPlayer(call.owner))) {
                    changed=true;
                    break;
                }
            }
            if (!changed) return;
        }
        reconcile(new Sources(server));
    }

    static void clear() { active.clear(); alerts.clear(); }
}
