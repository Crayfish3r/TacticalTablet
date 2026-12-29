package com.makar.utopia.shop;

import com.makar.utopia.Performance;
import com.makar.utopia.Utopia;
import com.makar.utopia.client.PeoplePanel;
import com.makar.utopia.network.RequestLimits;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;

import java.util.*;

@Mod.EventBusSubscriber(modid=Utopia.MOD_ID)
public final class People {
    private static final String VERSION="8";
    private static final net.minecraftforge.network.simple.SimpleChannel CHANNEL=NetworkRegistry.newSimpleChannel(
            ResourceLocation.fromNamespaceAndPath("utopia","people"),()->VERSION,VERSION::equals,VERSION::equals);
    private static final Map<UUID,Watch> watching=new HashMap<>();
    public static final int LIMIT=128;
    private static boolean rosterDirty,positionsDirty;
    private static final Map<UUID,Presence> online=new HashMap<>();
    public enum Action {
        OPEN, CLOSE, REQUEST, REMOVE, MESSAGE, RESYNC,
        DECLINE, STATUS, GOAL, BALANCE, COORDINATES, MESSAGES, INVITES, BLOCK, UNBLOCK,
        SHARE_PIN, ACCEPT_PIN, DECLINE_PIN,
        SOS_LIST, SOS_SEND, SOS_RESPOND, SOS_DECLINE, SOS_END, SOS_INCOMING,
        MONEY_VIEW, MONEY_INCOMING, MONEY_PREVIEW, MONEY_CONFIRM, MONEY_ASK, MONEY_ACCEPT, MONEY_DECLINE, STATS_VIEW
    }
    public enum Status { FREE, LOOKING, TRADING, BUSY, SILENT }
    public enum Goal { ANY, LOOT, CONTRACTS, EVENT }
    public enum Audience { ALL, FRIENDS, NONE }
    public enum Result { OK, DENIED, STALE, LIMIT, SAVE, SLOW, OFFLINE, INVALID,
        PIN_INVALID, PIN_FULL, PIN_EXISTS, PIN_QUEUE, PIN_PENDING, PIN_EXPIRED,
        SOS_ZONE, SOS_TRAINING, SOS_ACTIVE, SOS_WAIT, SOS_BUSY, SOS_GONE, SOS_FULL,
        MONEY_OFF, MONEY_FUNDS, MONEY_LIMIT, MONEY_GONE, MONEY_FULL, MONEY_STORAGE }
    public record Presence(Status status,Goal goal) {
        private static final Presence DEFAULT=new Presence(Status.FREE,Goal.ANY);
        public Presence {
            if (status!=Status.LOOKING && goal!=Goal.ANY) throw new IllegalArgumentException("Invalid goal");
        }
        boolean silent() { return status==Status.SILENT; }
    }
    public record Blocked(UUID id,String name) {}
    public record Settings(boolean balance,boolean coordinates,Audience messages,boolean requests,List<Blocked> blocks) {}
    public record Request(Action action,UUID target,String text,UUID stream,long revision,long serial,UUID reference,
                          SosNetwork.Draft sos,long cents) {
        public Request(Action action,UUID target,String text,UUID stream,long revision,long serial,UUID reference,SosNetwork.Draft sos) {
            this(action,target,text,stream,revision,serial,reference,sos,0);
        }
        public Request(Action action,UUID target,String text,UUID stream,long revision,long serial,UUID reference) {
            this(action,target,text,stream,revision,serial,reference,null);
        }
    }
    public record Reply(UUID stream,long serial,Result result,long revision,MoneyNetwork.Offer quote) {
        public Reply(UUID stream,long serial,Result result,long revision) { this(stream,serial,result,revision,null); }
    }
    public record Row(UUID id,String name,int completed,OptionalLong cents,int ping,boolean sent,boolean received,
                      Presence presence,boolean nearby,boolean visible,int x,int z) {
        public boolean friend() { return sent && received; }
        public Row move(Position pos) {
            boolean show=pos.visible && friend();
            return new Row(id,name,completed,cents,ping,sent,received,presence,nearby,show,show?pos.x:0,show?pos.z:0);
        }
    }

    private static final int NAME=1, COMPLETED=2, BALANCE=4, PING=8, LINKS=16, PRESENCE=32, ALL=63;
    public record Change(int mask,Row row) {
        public Row merge(Row old) {
            if (old==null) return mask==ALL?row:null;
            boolean links=(mask&LINKS)!=0;
            // A link change invalidates the previous grant, even if friendship itself survived.
            boolean show=!links && old.visible;
            return new Row(row.id,(mask&NAME)!=0?row.name:old.name,(mask&COMPLETED)!=0?row.completed:old.completed,
                    (mask&BALANCE)!=0?row.cents:old.cents,(mask&PING)!=0?row.ping:old.ping,
                    links?row.sent:old.sent,links?row.received:old.received,
                    (mask&PRESENCE)!=0?row.presence:old.presence,links?row.nearby:old.nearby,
                    show,show?old.x:0,show?old.z:0);
        }
    }
    public record Roster(UUID stream,long revision,boolean full,int loads,List<Change> changes,List<UUID> removed,
                         Optional<Settings> settings,Optional<SosNetwork.Update> calls,Optional<MoneyNetwork.Update> payments) {}
    public record Position(UUID id,boolean visible,int x,int z) {}
    public record Positions(UUID stream,long revision,List<Position> changes) {}
    public record Statistics(UUID stream,long serial,List<List<String>> pages) {
        public Statistics {
            if(serial<=0||pages.size()!=4)throw new IllegalArgumentException("Invalid statistics packet");
            pages=pages.stream().map(List::copyOf).toList();
            for(var page:pages){if(page.size()>16)throw new IllegalArgumentException("Too many statistics rows");for(var line:page)if(line.length()>160)throw new IllegalArgumentException("Statistics row too long");}
        }
    }
    private static void writeStatistics(Statistics packet,FriendlyByteBuf b){
        b.writeUUID(packet.stream()).writeVarLong(packet.serial());
        for(var page:packet.pages()){b.writeVarInt(page.size());for(var line:page)b.writeUtf(line,160);}
    }
    private static Statistics readStatistics(FriendlyByteBuf b){
        var stream=b.readUUID();long serial=b.readVarLong();var pages=new ArrayList<List<String>>();
        for(int i=0;i<4;i++){int count=b.readVarInt();if(count<0||count>16)throw new IllegalArgumentException("Statistics row count");var page=new ArrayList<String>();for(int n=0;n<count;n++)page.add(b.readUtf(160));pages.add(page);}
        if(b.isReadable())throw new IllegalArgumentException("Trailing statistics data");return new Statistics(stream,serial,pages);
    }
    public record Message(UUID id,long time,UUID from,UUID to,String name,String text,boolean notifyRecipient) {}
    private static boolean hasReference(Action action) {
        return action==Action.SHARE_PIN || action==Action.ACCEPT_PIN || action==Action.DECLINE_PIN
                || action==Action.SOS_RESPOND || action==Action.SOS_DECLINE || action==Action.SOS_END
                || action==Action.MONEY_ACCEPT || action==Action.MONEY_DECLINE || action==Action.MONEY_CONFIRM;
    }

    private static boolean amount(Action action) { return action==Action.MONEY_PREVIEW || action==Action.MONEY_ASK; }
    private static int textLimit(Action action) {
        return switch (action) {
            case MESSAGE -> 180;
            case SHARE_PIN, SOS_SEND, MONEY_PREVIEW, MONEY_ASK -> 80;
            default -> 0;
        };
    }
    private People() {}

    public static void register() {
        Waypoints.register(CHANNEL);
        PinInvites.register(CHANNEL);
        CHANNEL.messageBuilder(Request.class,0,NetworkDirection.PLAY_TO_SERVER)
                .encoder((r,b)->{b.writeEnum(r.action); b.writeUUID(r.target); b.writeUtf(r.text,textLimit(r.action));
                    b.writeUUID(r.stream).writeVarLong(r.revision).writeVarLong(r.serial);
                    if (hasReference(r.action)) b.writeUUID(r.reference);
                    if (r.action==Action.SOS_SEND) b.writeEnum(r.sos.reason()).writeBoolean(r.sos.everyone());
                    if (amount(r.action)) b.writeLong(r.cents);})
                .decoder(People::request)
                .consumerMainThread((r,c)->handle(c.get().getSender(),r)).add();
        CHANNEL.messageBuilder(Roster.class,1,NetworkDirection.PLAY_TO_CLIENT)
                .encoder(Performance.measurePayloadBy((Roster r)->r.full?Performance.Snapshot.PEOPLE_FULL:Performance.Snapshot.PEOPLE_DELTA, People::encode)).decoder(People::decode)
                .consumerMainThread((r,c)->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->PeoplePanel.accept(r))).add();
        CHANNEL.messageBuilder(Message.class,2,NetworkDirection.PLAY_TO_CLIENT)
                .encoder((m,b)->{b.writeUUID(m.id).writeLong(m.time);b.writeUUID(m.from);b.writeUUID(m.to);b.writeUtf(m.name,32);b.writeUtf(m.text,180);b.writeBoolean(m.notifyRecipient);})
                .decoder(b->new Message(b.readUUID(),b.readLong(),b.readUUID(),b.readUUID(),b.readUtf(32),b.readUtf(180),b.readBoolean()))
                .consumerMainThread((m,c)->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->PeoplePanel.receive(m,c.get().getNetworkManager()))).add();
        CHANNEL.messageBuilder(Positions.class,5,NetworkDirection.PLAY_TO_CLIENT)
                .encoder(Performance.measurePayload(Performance.Snapshot.FRIEND_POSITIONS, (packet,b)->{
                    b.writeUUID(packet.stream).writeVarLong(packet.revision).writeVarInt(packet.changes.size());
                    for (var pos:packet.changes) {
                        b.writeUUID(pos.id).writeBoolean(pos.visible);
                        if (pos.visible) b.writeInt(pos.x).writeInt(pos.z);
                    }
                })).decoder(b->{
                    UUID stream=b.readUUID();
                    long revision=b.readVarLong();
                    var changes=new ArrayList<Position>();
                    for (int n=size(b);n>0;n--) {
                        UUID id=b.readUUID();
                        boolean show=b.readBoolean();
                        changes.add(new Position(id,show,show?b.readInt():0,show?b.readInt():0));
                    }
                    return new Positions(stream,revision,List.copyOf(changes));
                }).consumerMainThread((r,c)->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->PeoplePanel.accept(r))).add();
        CHANNEL.messageBuilder(Reply.class,6,NetworkDirection.PLAY_TO_CLIENT)
                .encoder((r,b)->{b.writeUUID(r.stream).writeVarLong(r.serial);b.writeEnum(r.result).writeVarLong(r.revision);
                    b.writeBoolean(r.quote!=null);
                    if (r.quote!=null) MoneyNetwork.offer(b,r.quote);})
                .decoder(b->new Reply(b.readUUID(),b.readVarLong(),b.readEnum(Result.class),b.readVarLong(),b.readBoolean()?MoneyNetwork.offer(b):null))
                .consumerMainThread((r,c)->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->PeoplePanel.accept(r))).add();
        CHANNEL.messageBuilder(Statistics.class,9,NetworkDirection.PLAY_TO_CLIENT)
                .encoder(People::writeStatistics).decoder(People::readStatistics)
                .consumerMainThread((r,c)->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->PeoplePanel.accept(r))).add();
    }

    private static Request request(FriendlyByteBuf b) {
        var action=b.readEnum(Action.class);
        var request=new Request(action,b.readUUID(),b.readUtf(textLimit(action)),b.readUUID(),
                b.readVarLong(),b.readVarLong(),hasReference(action)?b.readUUID():null,
                action==Action.SOS_SEND?new SosNetwork.Draft(b.readEnum(SosNetwork.Reason.class),b.readBoolean()):null,
                amount(action)?b.readLong():0);
        if (amount(action) && !com.makar.utopia.persistence.player.PaymentHistory.valid(request.cents,request.text))
            throw new IllegalArgumentException("Invalid payment input");
        boolean control=action==Action.OPEN || action==Action.CLOSE || action==Action.RESYNC;
        if (b.isReadable() || (control ? request.revision!=0 || request.serial!=0 || !request.target.equals(request.stream)
                : request.revision<=0 || request.serial<=0)) throw new IllegalArgumentException("Invalid people request");
        return request;
    }

    private static void writeSettings(FriendlyByteBuf b,Settings s) {
        b.writeBoolean(s.balance).writeBoolean(s.coordinates);
        b.writeEnum(s.messages);
        b.writeBoolean(s.requests);
        b.writeVarInt(s.blocks.size());
        for (var entry:s.blocks) {
            b.writeUUID(entry.id);
            b.writeUtf(entry.name,32);
        }
    }

    private static Settings readSettings(FriendlyByteBuf b) {
        boolean balance=b.readBoolean(),coordinates=b.readBoolean();
        var messages=b.readEnum(Audience.class);
        boolean requests=b.readBoolean();
        var blocks=new ArrayList<Blocked>();
        for (int n=size(b);n>0;n--) blocks.add(new Blocked(b.readUUID(),b.readUtf(32)));
        return new Settings(balance,coordinates,messages,requests,List.copyOf(blocks));
    }

    private static void encode(Roster packet,FriendlyByteBuf b) {
        b.writeUUID(packet.stream).writeVarLong(packet.revision).writeBoolean(packet.full).writeByte(packet.loads);
        b.writeBoolean(packet.settings.isPresent());
        packet.settings.ifPresent(s->writeSettings(b,s));
        b.writeBoolean(packet.calls.isPresent());
        packet.calls.ifPresent(update->SosNetwork.write(update,b));
        b.writeBoolean(packet.payments.isPresent());
        packet.payments.ifPresent(update->MoneyNetwork.write(b,update));
        b.writeVarInt(packet.removed.size());
        for (var id:packet.removed) b.writeUUID(id);
        b.writeVarInt(packet.changes.size());
        for (var change:packet.changes) {
            var r=change.row;
            int mask=change.mask;
            b.writeUUID(r.id).writeByte(mask);
            if ((mask&NAME)!=0) b.writeUtf(r.name,32);
            if ((mask&COMPLETED)!=0) b.writeVarInt(r.completed);
            if ((mask&BALANCE)!=0) {
                b.writeBoolean(r.cents.isPresent());
                r.cents.ifPresent(b::writeVarLong);
            }
            if ((mask&PING)!=0) b.writeVarInt(r.ping);
            if ((mask&LINKS)!=0) b.writeBoolean(r.sent).writeBoolean(r.received).writeBoolean(r.nearby);
            if ((mask&PRESENCE)!=0) {
                b.writeEnum(r.presence.status);
                b.writeEnum(r.presence.goal);
            }
            if (packet.full) {
                b.writeBoolean(r.visible);
                if (r.visible) b.writeInt(r.x).writeInt(r.z);
            }
        }
    }

    private static int size(FriendlyByteBuf b) {
        int n=b.readVarInt();
        if (n<0 || n>LIMIT) throw new IllegalArgumentException("Invalid roster size");
        return n;
    }

    private static Roster decode(FriendlyByteBuf b) {
        UUID stream=b.readUUID();
        long revision=b.readVarLong();
        boolean full=b.readBoolean();
        int loads=b.readByte();
        if (revision<=0 || loads<(full?0:-1) || loads>3) throw new IllegalArgumentException("Invalid roster header");
        Optional<Settings> settings=b.readBoolean()?Optional.of(readSettings(b)):Optional.empty();
        Optional<SosNetwork.Update> calls=b.readBoolean()?Optional.of(SosNetwork.read(b)):Optional.empty();
        Optional<MoneyNetwork.Update> payments=b.readBoolean()?Optional.of(MoneyNetwork.read(b)):Optional.empty();
        if (full && (settings.isEmpty() || calls.isEmpty() || payments.isEmpty())) throw new IllegalArgumentException("Incomplete roster");
        var removed=new ArrayList<UUID>();
        for (int n=size(b);n>0;n--) removed.add(b.readUUID());
        var changes=new ArrayList<Change>();
        for (int n=size(b);n>0;n--) {
            UUID id=b.readUUID();
            int mask=b.readUnsignedByte();
            if (mask==0 || mask>ALL || full && mask!=ALL) throw new IllegalArgumentException("Invalid roster fields");
            String name=(mask&NAME)!=0?b.readUtf(32):"";
            int quests=(mask&COMPLETED)!=0?b.readVarInt():0;
            OptionalLong money=(mask&BALANCE)!=0 && b.readBoolean()?OptionalLong.of(b.readVarLong()):OptionalLong.empty();
            int ping=(mask&PING)!=0?b.readVarInt():0;
            boolean sent=(mask&LINKS)!=0 && b.readBoolean(),received=(mask&LINKS)!=0 && b.readBoolean();
            boolean nearby=(mask&LINKS)!=0 && b.readBoolean();
            var presence=(mask&PRESENCE)!=0?new Presence(b.readEnum(Status.class),b.readEnum(Goal.class)):Presence.DEFAULT;
            boolean visible=full && b.readBoolean();
            if (visible && !(sent && received)) throw new IllegalArgumentException("Invalid friend coordinates");
            changes.add(new Change(mask,new Row(id,name,quests,money,ping,sent,received,presence,nearby,visible,
                    visible?b.readInt():0,visible?b.readInt():0)));
        }
        return new Roster(stream,revision,full,loads,List.copyOf(changes),List.copyOf(removed),settings,calls,payments);
    }

    public static void send(Action action,UUID stream,String text) {
        send(action,stream,text,stream,0,0);
    }
    public static void send(Action action,UUID target,String text,UUID stream,long revision,long serial) {
        send(action,target,text,stream,revision,serial,null);
    }
    public static void send(Action action,UUID target,String text,UUID stream,long revision,long serial,UUID reference) {
        send(action,target,text,stream,revision,serial,reference,null);
    }
    public static void send(Action action,UUID target,String text,UUID stream,long revision,long serial,UUID reference,SosNetwork.Draft draft) {
        send(action,target,text,stream,revision,serial,reference,draft,0);
    }
    public static void send(Action action,UUID target,String text,UUID stream,long revision,long serial,UUID reference,
                            SosNetwork.Draft draft,long cents) {
        CHANNEL.sendToServer(new Request(action,target,text,stream,revision,serial,reference,draft,cents));
    }

    private static boolean wants(ServerPlayer p,ServerPlayer other) {
        if(!PlayerWallet.jsonSessionReady(p)||!PlayerWallet.jsonSessionReady(other))return false;
        return PlayerWallet.journal(p).getCompound("contacts").getBoolean(PlayerOwners.key(other));
    }
    public static boolean friends(ServerPlayer a,ServerPlayer b) {
        return a!=b && wants(a,b) && wants(b,a);
    }

    private static Presence presence(ServerPlayer p) { return online.getOrDefault(p.getUUID(),Presence.DEFAULT); }

    static boolean silent(ServerPlayer p) { return presence(p).silent(); }

    private static void reply(ServerPlayer p,Request r,Result result) {
        var watch=watching.get(p.getUUID());
        long revision=watch!=null && watch.stream.equals(r.stream)?watch.revision:0;
        var quote=result==Result.OK && (r.action==Action.MONEY_PREVIEW || r.action==Action.MONEY_ACCEPT)
                ?MoneyTransfers.quote(p):null;
        CHANNEL.send(PacketDistributor.PLAYER.with(()->p),new Reply(r.stream,r.serial,result,revision,quote));
    }

    private static void handle(ServerPlayer p,Request r) {
        if (p==null || p.server.getPlayerList().getPlayer(p.getUUID())!=p) return;
        var category=switch (r.action) {
            case OPEN -> RequestLimits.Action.ROSTER_OPEN;
            case CLOSE -> RequestLimits.Action.ROSTER_CLOSE;
            case RESYNC -> RequestLimits.Action.RESYNC;
            case MESSAGE -> RequestLimits.Action.MESSAGE;
            case MONEY_ASK -> RequestLimits.Action.MONEY_ASK;
            case MONEY_PREVIEW, MONEY_ACCEPT -> RequestLimits.Action.MONEY_PREVIEW;
            case MONEY_CONFIRM -> RequestLimits.Action.MONEY_CONFIRM;
            case MONEY_VIEW, MONEY_DECLINE, MONEY_INCOMING -> RequestLimits.Action.MONEY_VIEW;
            case SOS_LIST -> RequestLimits.Action.SOS_LIST;
            case SOS_SEND -> RequestLimits.Action.SOS_SEND;
            case SOS_RESPOND, SOS_DECLINE, SOS_END -> RequestLimits.Action.SOS_DECISION;
            case SHARE_PIN -> RequestLimits.Action.PIN_SHARE;
            case ACCEPT_PIN, DECLINE_PIN -> RequestLimits.Action.PIN_DECISION;
            case REQUEST, REMOVE, DECLINE -> RequestLimits.Action.FRIEND;
            default -> RequestLimits.Action.PEOPLE_PROFILE;
        };
        var id=p.getUUID();
        var watch=watching.get(id);
        boolean current=watch!=null && watch.stream.equals(r.stream);
        if (!RequestLimits.allow(p,category)) {
            if (current && p.server.getTickCount()>=watch.nextWarning) {
                watch.nextWarning=p.server.getTickCount()+20;
                reply(p,r,Result.SLOW);
            }
            return;
        }
        if (r.action==Action.CLOSE) {
            if (current) { watching.remove(id); MoneyTransfers.invalidate(id); }
            return;
        }
        if (!valid(p)) { watching.remove(id); reply(p,r,Result.DENIED); return; }
        if (r.action==Action.OPEN || r.action==Action.RESYNC) {
            if (!current) {
                if (r.action==Action.RESYNC) { reply(p,r,Result.STALE); return; }
                watch=new Watch(r.stream);
                watching.put(id,watch);
            }
            MoneyTransfers.invalidate(id);
            watch.roster(p,sample(p.server),true);
            if (r.action==Action.OPEN) Waypoints.sync(p);
            return;
        }
        if (!current || r.serial<=watch.lastSerial || r.revision!=watch.revision) {
            reply(p,r,Result.STALE);
            return;
        }
        watch.lastSerial=r.serial;
        reply(p,r,act(p,r,watch));
    }

    private static Result act(ServerPlayer p,Request r,Watch watch) {
        boolean self=p.getUUID().equals(r.target);
        switch (r.action) {
            case STATS_VIEW -> {
                if(!self||!PlayerWallet.namedUsable())return Result.DENIED;
                try{
                    var data=PlayerStatisticsView.snapshot(p.getUUID(),p);
                    CHANNEL.send(PacketDistributor.PLAYER.with(()->p),new Statistics(r.stream,r.serial,PlayerStatisticsView.pages(data)));
                    return Result.OK;
                }catch(java.io.IOException|RuntimeException ex){PlayerWallet.requireKnownOutcome(ex);PlayerWallet.reportFailure("Player statistics view failed",ex);return Result.SAVE;}
            }
            case MONEY_VIEW -> {
                if (!self) return Result.INVALID;
                syncMoney(p);
                return Result.OK;
            }
            case MONEY_INCOMING -> {
                if (!self || !MoneyTransfers.available(p)) return Result.MONEY_OFF;
                var journal=TransactionService.journal(p);
                PeoplePrivacy.cycle(journal,r.action);
                var result=save(p,journal);
                if (result==Result.OK) syncMoney(p);
                return result;
            }
            case MONEY_ASK, MONEY_PREVIEW, MONEY_CONFIRM, MONEY_ACCEPT, MONEY_DECLINE -> {
                if ((r.action==Action.MONEY_PREVIEW || r.action==Action.MONEY_ASK) && !watch.rows.containsKey(r.target))
                    return Result.OFFLINE;
                return MoneyTransfers.act(p,r);
            }
            case SOS_LIST -> {
                if (!self) return Result.INVALID;
                watch.calls(p,new EmergencySos.Sources(p.server));
                return Result.OK;
            }
            case SOS_SEND -> {
                if (!self) return Result.INVALID;
                var result=EmergencySos.send(p,r.sos,r.text);
                if (result!=Result.OK) watch.calls(p,new EmergencySos.Sources(p.server));
                return result;
            }
            case SOS_RESPOND, SOS_DECLINE, SOS_END -> {
                return EmergencySos.decide(p,r,watch.sos);
            }
            case STATUS, GOAL -> {
                if (!self) return Result.INVALID;
                var old=presence(p);
                if (r.action==Action.GOAL && old.status!=Status.LOOKING) return Result.INVALID;
                var next=r.action==Action.STATUS
                        ?new Presence(Status.values()[(old.status.ordinal()+1)%Status.values().length],Goal.ANY)
                        :new Presence(old.status,Goal.values()[(old.goal.ordinal()+1)%Goal.values().length]);
                online.put(r.target,next);
                changed(p,false);
                return Result.OK;
            }
            case BALANCE, COORDINATES, MESSAGES, INVITES, UNBLOCK, SOS_INCOMING -> {
                if (r.action==Action.UNBLOCK && self || r.action!=Action.UNBLOCK && !self) return Result.INVALID;
                if (r.action==Action.SOS_INCOMING && !EmergencySos.eligible(p)) return Result.SOS_ZONE;
                var journal=TransactionService.journal(p);
                if (r.action==Action.UNBLOCK) {
                    var blocks=journal.getCompound(PeoplePrivacy.BLOCKS);
                    if (watch.settings.blocks.stream().noneMatch(entry->entry.id.equals(r.target))) return Result.INVALID;
                    String key=PlayerOwners.blockKey(r.target);
                    if (key==null || !blocks.contains(key)) return Result.INVALID;
                    blocks.remove(key);
                } else PeoplePrivacy.cycle(journal,r.action);
                var result=save(p,journal);
                if (result==Result.OK && (r.action==Action.SOS_INCOMING || r.action==Action.MESSAGES))
                    watch.calls(p,new EmergencySos.Sources(p.server));
                return result;
            }
            case ACCEPT_PIN, DECLINE_PIN -> {
                return PinInvites.decide(p,r.target,r.reference,r.action==Action.ACCEPT_PIN);
            }
            case REQUEST, REMOVE, DECLINE, BLOCK, MESSAGE, SHARE_PIN -> { }
            default -> { return Result.INVALID; }
        }
        if (self || !watch.rows.containsKey(r.target)) return Result.INVALID;
        var other=p.server.getPlayerList().getPlayer(r.target);
        if (other==null || !PlayerWallet.ready(other)) return Result.OFFLINE;
        var mine=PeoplePrivacy.read(p,PlayerWallet.journal(p));
        var theirs=PeoplePrivacy.read(other,PlayerWallet.journal(other));
        if (r.action==Action.MESSAGE || r.action==Action.SHARE_PIN) {
            if (!theirs.acceptsMessage(mine)) return Result.DENIED;
            if (r.action==Action.SHARE_PIN) return PinInvites.share(p,other,r.reference,r.text,!presence(other).silent());
            var text=r.text.strip();
            if (text.isEmpty() || text.chars().anyMatch(ch->Character.isISOControl(ch) || ch==167)) return Result.INVALID;
            var msg=new Message(UUID.randomUUID(),System.currentTimeMillis(),p.getUUID(),other.getUUID(),p.getGameProfile().getName(),text,!presence(other).silent());
            CHANNEL.send(PacketDistributor.PLAYER.with(()->other),msg);
            CHANNEL.send(PacketDistributor.PLAYER.with(()->p),new Message(msg.id,msg.time,msg.from,msg.to,other.getGameProfile().getName(),msg.text,false));
            return Result.OK;
        }
        if (r.action==Action.BLOCK) {
            if (mine.blocks().contains(theirs.owner())) return Result.INVALID;
            if (mine.blocks().size()>=LIMIT) return Result.LIMIT;
            var journal=TransactionService.journal(p);
            var blocks=journal.getCompound(PeoplePrivacy.BLOCKS);
            blocks.putString(theirs.owner(),other.getGameProfile().getName());
            journal.put(PeoplePrivacy.BLOCKS,blocks);
            return save(p,journal);
        }
        boolean invite=r.action==Action.REQUEST;
        boolean decline=r.action==Action.DECLINE;
        var row=watch.rows.get(r.target);
        if (row.sent!=mine.wants(theirs) || row.received!=theirs.wants(mine)) return Result.STALE;
        if (decline) {
            // Only the addressee can reject a still one-way request. Remove that one flag at its source.
            if (row.sent || !row.received) return Result.INVALID;
        } else {
            if (invite==row.sent) return Result.INVALID;
            if (invite && !theirs.acceptsRequest(mine)) return Result.DENIED;
            if (invite && mine.contacts().size()>=LIMIT) return Result.LIMIT;
        }
        var owner=decline?other:p;
        var journal=TransactionService.journal(owner);
        var contacts=journal.getCompound("contacts");
        if (invite) contacts.putBoolean(theirs.owner(),true);
        else contacts.remove(decline?mine.owner():theirs.owner());
        journal.put("contacts",contacts);
        var result=save(owner,journal);
        if (result==Result.OK && invite && !presence(other).silent())
            other.sendSystemMessage(Component.translatable(row.received?"people.utopia.accepted":"people.utopia.invited",
                    p.getGameProfile().getName()));
        return result;
    }

    private static Result save(ServerPlayer p,CompoundTag journal) {
        if (!PlayerWallet.initialize(p) || !PlayerWallet.commit(p,Map.of(),PlayerWallet.balance(p),journal)) return Result.SAVE;
        PinInvites.changed(p,false);
        EmergencySos.changed(p);
        MoneyTransfers.changed(p,false);
        changed(p,true);
        return Result.OK;
    }

    static boolean viewing(ServerPlayer p) { return watching.containsKey(p.getUUID()); }

    static int contracts(net.minecraft.nbt.CompoundTag j) {
        return ContractOutcome.completed(j);
    }

    private static int completed(net.minecraft.nbt.CompoundTag j) {
        var story=Delivery.stage(j);
        int completedStory=StoryRework.completed(j);
        int count=completedStory>=0?completedStory:story==DeliveryRules.Stage.END?4:story.chapter()-1;
        var trust=j.getCompound(TrustStory.KEY);
        for (var episode:TrustStory.ALL) if (trust.getBoolean(episode.id())) count++;
        return (int)Math.min(Integer.MAX_VALUE,(long)count+contracts(j));
    }

    private record Profile(ServerPlayer player,String name,int completed,long cents,int ping,PeoplePrivacy privacy,
                           Presence presence) {
        static Profile read(ServerPlayer p) {
            var j=PlayerWallet.journal(p);
            return new Profile(p,p.getGameProfile().getName(),People.completed(j),PlayerWallet.balance(p),
                    p.latency,PeoplePrivacy.read(p,j),People.presence(p));
        }
    }

    // Shared for one server tick only. No live players are retained by a subscription.
    private static Map<UUID,Profile> sample(MinecraftServer server) {
        Map<UUID,Profile> profiles=new LinkedHashMap<>();
        for (var player:server.getPlayerList().getPlayers()) {
            if (!PlayerWallet.ready(player)) continue;
            profiles.put(player.getUUID(),Profile.read(player));
            if (profiles.size()==LIMIT) break;
        }
        return profiles;
    }

    private static boolean canLocate(ServerPlayer viewer,PeoplePrivacy mine,ServerPlayer other,PeoplePrivacy theirs) {
        return viewer.level()==other.level() && !other.isSpectator() && theirs.coordinates() && theirs.sharesWith(mine);
    }

    private static final class Watch {
        final UUID stream;
        MoneyNetwork.View payments;
        final EmergencySos.Feed sos=new EmergencySos.Feed();
        final Map<UUID,Row> rows=new HashMap<>();
        final Set<UUID> mutual=new HashSet<>();
        long revision,nextWarning,lastSerial;
        int loads=-1;
        Settings settings;

        Watch(UUID stream) { this.stream=stream; }

        private void update(ServerPlayer viewer,PeoplePrivacy mine,Profile profile,boolean full,List<Change> changes) {
            var other=profile.player;
            var id=other.getUUID();
            var old=rows.get(id);
            var theirs=profile.privacy;
            boolean sent=viewer!=other && mine.wants(theirs);
            boolean received=viewer!=other && theirs.wants(mine);
            boolean friends=sent && received;
            // The existing local radar uses entities already tracked by Minecraft. It must not
            // recreate a hidden friend marker or disclose a block reason to the viewer.
            boolean nearby=viewer!=other && !friends && theirs.coordinates() && !mine.blocked(theirs);
            OptionalLong cents=viewer==other || theirs.balance() && theirs.sharesWith(mine)
                    ?OptionalLong.of(profile.cents):OptionalLong.empty();
            boolean allowed=friends && canLocate(viewer,mine,other,theirs);
            int mask=old==null?ALL:0;
            if (old!=null) {
                if (!old.name.equals(profile.name)) mask|=NAME;
                if (old.completed!=profile.completed) mask|=COMPLETED;
                if (!old.cents.equals(cents)) mask|=BALANCE;
                if (old.ping!=profile.ping) mask|=PING;
                if (!old.presence.equals(profile.presence)) mask|=PRESENCE;
                if (old.sent!=sent || old.received!=received || old.nearby!=nearby || old.visible && !allowed) mask|=LINKS;
            }
            if (mask==0) return;
            if (friends) mutual.add(id);
            else mutual.remove(id);
            boolean visible=allowed && (full || (mask&LINKS)==0 && old!=null && old.visible);
            var row=new Row(id,profile.name,profile.completed,cents,profile.ping,sent,received,profile.presence,nearby,visible,
                    visible?(full?other.getBlockX():old.x):0,visible?(full?other.getBlockZ():old.z):0);
            changes.add(new Change(mask,row));
            rows.put(id,row);
        }

        void roster(ServerPlayer viewer,Map<UUID,Profile> profiles,boolean full) {
            // Reserve a slot for the viewer even when the server exceeds the wire limit.
            if (!profiles.containsKey(viewer.getUUID())) {
                profiles=new LinkedHashMap<>(profiles);
                if (profiles.size()>=LIMIT) profiles.remove(profiles.keySet().iterator().next());
                profiles.put(viewer.getUUID(),Profile.read(viewer));
            }
            var removed=new ArrayList<UUID>();
            if (full) {
                rows.clear();
                mutual.clear();
            } else {
                for (var it=rows.keySet().iterator();it.hasNext();) {
                    UUID id=it.next();
                    if (profiles.containsKey(id)) continue;
                    it.remove();
                    mutual.remove(id);
                    removed.add(id);
                }
            }
            var changes=new ArrayList<Change>();
            var mine=profiles.get(viewer.getUUID()).privacy;
            for (var profile:profiles.values()) update(viewer,mine,profile,full,changes);
            var next=mine.settings();
            send(viewer,full,changes,removed,full || !next.equals(settings)?next:null);
        }

        void send(ServerPlayer viewer,boolean full,List<Change> changes,List<UUID> removed,Settings preferences) {
            send(viewer,full,changes,removed,preferences,
                    full?sos.update(viewer,new EmergencySos.Sources(viewer.server),true):null);
        }

        void calls(ServerPlayer viewer,EmergencySos.Sources sources) {
            var update=sos.update(viewer,sources,false);
            if (update!=null) send(viewer,false,List.of(),List.of(),null,update);
        }

        private void send(ServerPlayer viewer,boolean full,List<Change> changes,List<UUID> removed,
                          Settings preferences,SosNetwork.Update calls) {
            send(viewer,full,changes,removed,preferences,calls,full?MoneyTransfers.snapshot(viewer):null);
        }

        private void send(ServerPlayer viewer,boolean full,List<Change> changes,List<UUID> removed,
                          Settings preferences,SosNetwork.Update calls,MoneyNetwork.Update money) {
            int carried=Shipment.carried(viewer);
            if (!full && carried==loads && changes.isEmpty() && removed.isEmpty() && preferences==null && calls==null && money==null) return;
            if (money!=null) payments=money.view();
            var packet=new Roster(stream,++revision,full,full || carried!=loads?carried:-1,
                    List.copyOf(changes),List.copyOf(removed),Optional.ofNullable(preferences),Optional.ofNullable(calls),Optional.ofNullable(money));
            if (preferences!=null) settings=preferences;
            loads=carried;
            var metric=full?Performance.Snapshot.PEOPLE_FULL:Performance.Snapshot.PEOPLE_DELTA;
            metric.built();
            CHANNEL.send(PacketDistributor.PLAYER.with(()->viewer),packet);
            metric.sent();
        }

        void positions(ServerPlayer viewer,Map<UUID,PeoplePrivacy> policies) {
            if (mutual.isEmpty()) return;
            var mine=policies.computeIfAbsent(viewer.getUUID(),id->PeoplePrivacy.read(viewer,PlayerWallet.journal(viewer)));
            List<Position> changes=null;
            for (UUID id:mutual) {
                var old=rows.get(id);
                var other=viewer.server.getPlayerList().getPlayer(id);
                var theirs=other==null?null:policies.computeIfAbsent(id,key->PlayerWallet.ready(other)
                        ?PeoplePrivacy.read(other,PlayerWallet.journal(other)):null);
                boolean show=theirs!=null && canLocate(viewer,mine,other,theirs);
                int x=show?other.getBlockX():0, z=show?other.getBlockZ():0;
                if (old.visible==show && old.x==x && old.z==z) continue;
                if (changes==null) changes=new ArrayList<>();
                var position=new Position(id,show,x,z);
                changes.add(position);
                rows.put(id,old.move(position));
            }
            if (changes==null) return;
            var packet=new Positions(stream,++revision,List.copyOf(changes));
            Performance.Snapshot.FRIEND_POSITIONS.built();
            CHANNEL.send(PacketDistributor.PLAYER.with(()->viewer),packet);
            Performance.Snapshot.FRIEND_POSITIONS.sent();
        }
    }

    // Publish only the affected row to peers. Only the owner can receive their own settings.
    private static void changed(ServerPlayer p,boolean links) {
        var profile=Profile.read(p);
        for (var entry:watching.entrySet()) {
            var watch=entry.getValue();
            if (!watch.rows.containsKey(p.getUUID())) continue;
            var viewer=p.server.getPlayerList().getPlayer(entry.getKey());
            if (viewer==null || !valid(viewer)) continue;
            if (viewer==p && links) {
                watch.roster(viewer,sample(p.server),false);
            } else {
                var changes=new ArrayList<Change>(1);
                watch.update(viewer,PeoplePrivacy.read(viewer,PlayerWallet.journal(viewer)),profile,false,changes);
                if (!changes.isEmpty()) watch.send(viewer,false,changes,List.of(),null);
            }
        }
        // Revocations have already been sent via LINKS. New grants use the normal position cadence.
    }

    static void syncMoney(ServerPlayer viewer) {
        var watch=watching.get(viewer.getUUID());
        if (watch==null || !valid(viewer)) return;
        var update=MoneyTransfers.snapshot(viewer);
        if (!update.view().equals(watch.payments)) watch.send(viewer,false,List.of(),List.of(),null,null,update);
    }

    static void paid(ServerPlayer payer,ServerPlayer recipient) {
        for (var player:List.of(payer,recipient)) {
            changed(player,false);
            syncMoney(player);
        }
    }

    static void syncSos(EmergencySos.Sources sources) {
        for (var entry:watching.entrySet()) {
            var viewer=sources.server.getPlayerList().getPlayer(entry.getKey());
            if (viewer!=null && valid(viewer)) entry.getValue().calls(viewer,sources);
        }
    }

    private static boolean valid(ServerPlayer player) {
        return PlayerWallet.ready(player) && player.isAlive() && !player.isSpectator() && player.containerMenu==player.inventoryMenu;
    }

    @SubscribeEvent public static void tick(TickEvent.ServerTickEvent event) {
        if (event.phase!=TickEvent.Phase.END) return;
        var server=event.getServer();
        int tick=server.getTickCount();
        if (tick%20==0) {
            PinInvites.expire(server);
            EmergencySos.sweep(server);
            MoneyTransfers.expire(server);
        }
        if (watching.isEmpty()) return;
        if (!rosterDirty && !positionsDirty && tick%20!=0) return;
        long started=Performance.Time.PEOPLE_TICK.start();
        try {
            var profiles=rosterDirty || tick%60==0?sample(server):null;
            // In named storage journal() returns a defensive copy. Share it across viewers this tick.
            var policies=new HashMap<UUID,PeoplePrivacy>();
            if (profiles!=null) profiles.forEach((id,profile)->policies.put(id,profile.privacy));
            rosterDirty=positionsDirty=false;
            for (var it=watching.entrySet().iterator();it.hasNext();) {
                var entry=it.next();
                var viewer=server.getPlayerList().getPlayer(entry.getKey());
                if (viewer==null || !valid(viewer)) { it.remove(); continue; }
                var watch=entry.getValue();
                if (profiles!=null) watch.roster(viewer,profiles,false);
                else watch.send(viewer,false,List.of(),List.of(),null);
                watch.positions(viewer,policies);
            }
        } finally { Performance.Time.PEOPLE_TICK.end(started); }
    }

    @SubscribeEvent public static void login(PlayerEvent.PlayerLoggedInEvent e) {
        if (e.getEntity() instanceof ServerPlayer) rosterDirty=true;
    }
    @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.LOWEST)
    public static void death(net.minecraftforge.event.entity.living.LivingDeathEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) {
            EmergencySos.leave(p);
            MoneyTransfers.changed(p,true);
        }
    }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) {
            EmergencySos.leave(p);
            positionsDirty=true;
            Waypoints.sync(p);
        }
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) {
            watching.remove(p.getUUID());
            online.remove(p.getUUID());
            MoneyTransfers.changed(p,true);
            PinInvites.changed(p,true);
            EmergencySos.leave(p);
            rosterDirty=true;
        }
    }
    @SubscribeEvent public static void stop(ServerStoppedEvent e) {
        watching.clear();
        online.clear();
        PinInvites.clear();
        EmergencySos.clear();
        MoneyTransfers.clear();
        rosterDirty=positionsDirty=false;
    }
}
