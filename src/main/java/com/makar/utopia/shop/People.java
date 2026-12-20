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
    private static final String VERSION="3";
    private static final net.minecraftforge.network.simple.SimpleChannel CHANNEL=NetworkRegistry.newSimpleChannel(
            ResourceLocation.fromNamespaceAndPath("utopia","people"),()->VERSION,VERSION::equals,VERSION::equals);
    private static final Map<UUID,Watch> watching=new HashMap<>();
    public static final int LIMIT=128;
    private static boolean rosterDirty,positionsDirty;
    public enum Action { OPEN, CLOSE, REQUEST, REMOVE, MESSAGE, RESYNC }
    public record Request(Action action,UUID target,String text) {}
    public record Row(UUID id,String name,int completed,long cents,int ping,boolean sent,boolean received,
                      boolean visible,int x,int z) {
        public Row move(Position pos) {
            boolean show=pos.visible && sent && received;
            return new Row(id,name,completed,cents,ping,sent,received,show,show?pos.x:0,show?pos.z:0);
        }
    }

    private static final int NAME=1, COMPLETED=2, BALANCE=4, PING=8, LINKS=16, ALL=31;
    public record Change(int mask,Row row) {
        public Row merge(Row old) {
            if (old==null) return mask==ALL?row:null;
            boolean sent=(mask&LINKS)!=0?row.sent:old.sent;
            boolean received=(mask&LINKS)!=0?row.received:old.received;
            boolean show=sent && received && old.visible;
            return new Row(row.id,(mask&NAME)!=0?row.name:old.name,(mask&COMPLETED)!=0?row.completed:old.completed,
                    (mask&BALANCE)!=0?row.cents:old.cents,(mask&PING)!=0?row.ping:old.ping,sent,received,
                    show,show?old.x:0,show?old.z:0);
        }
    }
    public record Roster(UUID stream,long revision,boolean full,int loads,List<Change> changes,List<UUID> removed) {}
    public record Position(UUID id,boolean visible,int x,int z) {}
    public record Positions(UUID stream,long revision,List<Position> changes) {}
    public record Message(UUID from,UUID to,String name,String text) {}
    private People() {}

    public static void register() {
        Waypoints.register(CHANNEL);
        CHANNEL.messageBuilder(Request.class,0,NetworkDirection.PLAY_TO_SERVER)
                .encoder((r,b)->{b.writeEnum(r.action); b.writeUUID(r.target); b.writeUtf(r.text,180);})
                .decoder(b->new Request(b.readEnum(Action.class),b.readUUID(),b.readUtf(180)))
                .consumerMainThread((r,c)->handle(c.get().getSender(),r)).add();
        CHANNEL.messageBuilder(Roster.class,1,NetworkDirection.PLAY_TO_CLIENT)
                .encoder(Performance.measurePayloadBy((Roster r)->r.full?Performance.Snapshot.PEOPLE_FULL:Performance.Snapshot.PEOPLE_DELTA, People::encode)).decoder(People::decode)
                .consumerMainThread((r,c)->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->PeoplePanel.accept(r))).add();
        CHANNEL.messageBuilder(Message.class,2,NetworkDirection.PLAY_TO_CLIENT)
                .encoder((m,b)->{b.writeUUID(m.from);b.writeUUID(m.to);b.writeUtf(m.name,32);b.writeUtf(m.text,180);})
                .decoder(b->new Message(b.readUUID(),b.readUUID(),b.readUtf(32),b.readUtf(180)))
                .consumerMainThread((m,c)->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->PeoplePanel.receive(m))).add();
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
    }

    private static void encode(Roster packet,FriendlyByteBuf b) {
        b.writeUUID(packet.stream).writeVarLong(packet.revision).writeBoolean(packet.full).writeByte(packet.loads);
        b.writeVarInt(packet.removed.size());
        for (var id:packet.removed) b.writeUUID(id);
        b.writeVarInt(packet.changes.size());
        for (var change:packet.changes) {
            var r=change.row;
            int mask=change.mask;
            b.writeUUID(r.id).writeByte(mask);
            if ((mask&NAME)!=0) b.writeUtf(r.name,32);
            if ((mask&COMPLETED)!=0) b.writeVarInt(r.completed);
            if ((mask&BALANCE)!=0) b.writeVarLong(r.cents);
            if ((mask&PING)!=0) b.writeVarInt(r.ping);
            if ((mask&LINKS)!=0) b.writeBoolean(r.sent).writeBoolean(r.received);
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
        var removed=new ArrayList<UUID>();
        for (int n=size(b);n>0;n--) removed.add(b.readUUID());
        var changes=new ArrayList<Change>();
        for (int n=size(b);n>0;n--) {
            UUID id=b.readUUID();
            int mask=b.readUnsignedByte();
            if (mask==0 || mask>ALL || full && mask!=ALL) throw new IllegalArgumentException("Invalid roster fields");
            String name=(mask&NAME)!=0?b.readUtf(32):"";
            int quests=(mask&COMPLETED)!=0?b.readVarInt():0;
            long money=(mask&BALANCE)!=0?b.readVarLong():0;
            int ping=(mask&PING)!=0?b.readVarInt():0;
            boolean sent=(mask&LINKS)!=0 && b.readBoolean(),received=(mask&LINKS)!=0 && b.readBoolean();
            boolean visible=full && b.readBoolean();
            if (visible && !(sent && received)) throw new IllegalArgumentException("Invalid friend coordinates");
            changes.add(new Change(mask,new Row(id,name,quests,money,ping,sent,received,visible,
                    visible?b.readInt():0,visible?b.readInt():0)));
        }
        return new Roster(stream,revision,full,loads,List.copyOf(changes),List.copyOf(removed));
    }

    public static void send(Action a,UUID id,String text) { CHANNEL.sendToServer(new Request(a,id,text)); }

    private static boolean wants(ServerPlayer p,ServerPlayer other) {
        if(!PlayerWallet.jsonSessionReady(p)||!PlayerWallet.jsonSessionReady(other))return false;
        return PlayerWallet.journal(p).getCompound("contacts").getBoolean(PlayerOwners.key(other));
    }
    public static boolean friends(ServerPlayer a,ServerPlayer b) {
        return a!=b && wants(a,b) && wants(b,a);
    }

    private static void handle(ServerPlayer p,Request r) {
        var category=switch (r.action) {
            case OPEN -> RequestLimits.Action.ROSTER_OPEN;
            case CLOSE -> RequestLimits.Action.ROSTER_CLOSE;
            case RESYNC -> RequestLimits.Action.RESYNC;
            case MESSAGE -> RequestLimits.Action.MESSAGE;
            case REQUEST, REMOVE -> RequestLimits.Action.FRIEND;
        };
        if (!RequestLimits.allow(p,category)) {
            if (p!=null && r.action==Action.MESSAGE) {
                var viewer=watching.get(p.getUUID());
                if (viewer!=null && p.server.overworld().getGameTime()>=viewer.nextWarning) {
                    viewer.nextWarning=p.server.overworld().getGameTime()+20;
                    p.displayClientMessage(Component.literal("Слишком часто • сообщение не отправлено"),true);
                }
            }
            return;
        }
        var id=p.getUUID();
        var watch=watching.get(id);
        if (r.action==Action.CLOSE) {
            if (watch!=null && watch.stream.equals(r.target)) watching.remove(id);
            return;
        }
        if (!valid(p)) return;
        if (r.action==Action.OPEN || r.action==Action.RESYNC) {
            if (watch==null || !watch.stream.equals(r.target)) {
                if (r.action==Action.RESYNC) return;
                watch=new Watch(r.target);
                watching.put(id,watch);
            }
            watch.roster(p,sample(p.server),true);
            if (r.action==Action.OPEN) Waypoints.sync(p);
            return;
        }
        if (watch==null) return;
        ServerPlayer other=p.server.getPlayerList().getPlayer(r.target);
        if (other==null || p==other || !PlayerWallet.jsonSessionReady(other)) return;
        if (r.action==Action.MESSAGE) {
            var text=r.text.strip();
            if (text.isEmpty() || text.chars().anyMatch(ch->Character.isISOControl(ch) || ch==167)) return;
            var msg=new Message(id,other.getUUID(),p.getGameProfile().getName(),text);
            CHANNEL.send(PacketDistributor.PLAYER.with(()->other),msg);
            CHANNEL.send(PacketDistributor.PLAYER.with(()->p),msg);
            return;
        }
        boolean invite=r.action==Action.REQUEST;
        if (wants(p,other)==invite || !PlayerWallet.initialize(p)) return;
        var j=PlayerWallet.journal(p).copy();
        var contacts=j.getCompound("contacts");
        if (invite) {
            if (contacts.size()>=LIMIT) return;
            contacts.putBoolean(PlayerOwners.key(other),true);
        } else contacts.remove(PlayerOwners.key(other));
        j.put("contacts",contacts);
        if (!PlayerWallet.commit(p,Map.of(),PlayerWallet.balance(p),j)) {
            p.sendSystemMessage(Component.literal("Не удалось сохранить контакты"));
            return;
        }
        linkChanged(p,other);
        linkChanged(other,p);
        if (invite) other.sendSystemMessage(Component.literal(p.getGameProfile().getName()+
                (friends(p,other)?" • Теперь вы друзья":" • Запрос в друзья. Tab → Игроки")));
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

    private record Profile(ServerPlayer player,String name,int completed,long cents,int ping,CompoundTag contacts) {
        Profile(ServerPlayer p) {
            this(p,p.getGameProfile().getName(),People.completed(PlayerWallet.journal(p)),PlayerWallet.balance(p),
                    p.latency,PlayerWallet.journal(p).getCompound("contacts"));
        }
    }

    // Shared for one server tick only. No live players are retained by a subscription.
    private static Map<UUID,Profile> sample(MinecraftServer server) {
        Map<UUID,Profile> profiles=new LinkedHashMap<>();
        for (var player:server.getPlayerList().getPlayers()) {
            if(!PlayerWallet.jsonSessionReady(player))continue;
            profiles.put(player.getUUID(),new Profile(player));
            if (profiles.size()==LIMIT) break;
        }
        return profiles;
    }

    private static final class Watch {
        final UUID stream;
        final Map<UUID,Row> rows=new HashMap<>();
        final Set<UUID> mutual=new HashSet<>();
        long revision,nextWarning;
        int loads=-1;

        Watch(UUID stream) { this.stream=stream; }

        private void update(ServerPlayer viewer,CompoundTag contacts,Profile profile,boolean full,List<Change> changes) {
            var other=profile.player;
            var id=other.getUUID();
            var old=rows.get(id);
            boolean sent=viewer!=other && contacts.getBoolean(PlayerOwners.key(other));
            boolean received=viewer!=other && profile.contacts.getBoolean(PlayerOwners.key(viewer));
            int mask=old==null?ALL:0;
            if (old!=null) {
                if (!old.name.equals(profile.name)) mask|=NAME;
                if (old.completed!=profile.completed) mask|=COMPLETED;
                if (old.cents!=profile.cents) mask|=BALANCE;
                if (old.ping!=profile.ping) mask|=PING;
                if (old.sent!=sent || old.received!=received) mask|=LINKS;
            }
            if (mask==0) return;
            if (sent && received) mutual.add(id);
            else mutual.remove(id);
            // Coordinates are carried only by a full snapshot or a separately authorized position update.
            boolean visible=sent && received && (full?viewer.level()==other.level() && !other.isSpectator()
                    :old!=null && old.visible);
            var row=new Row(id,profile.name,profile.completed,profile.cents,profile.ping,sent,received,visible,
                    visible?(full?other.getBlockX():old.x):0,visible?(full?other.getBlockZ():old.z):0);
            changes.add(new Change(mask,row));
            rows.put(id,row);
        }

        void roster(ServerPlayer viewer,Map<UUID,Profile> profiles,boolean full) {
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
            var contacts=PlayerWallet.journal(viewer).getCompound("contacts");
            for (var profile:profiles.values()) update(viewer,contacts,profile,full,changes);
            send(viewer,full,changes,removed);
        }

        void send(ServerPlayer viewer,boolean full,List<Change> changes,List<UUID> removed) {
            int carried=Shipment.carried(viewer);
            if (!full && carried==loads && changes.isEmpty() && removed.isEmpty()) return;
            var packet=new Roster(stream,++revision,full,full || carried!=loads?carried:-1,
                    List.copyOf(changes),List.copyOf(removed));
            loads=carried;
            var metric=full?Performance.Snapshot.PEOPLE_FULL:Performance.Snapshot.PEOPLE_DELTA;
            metric.built();
            CHANNEL.send(PacketDistributor.PLAYER.with(()->viewer),packet);
            metric.sent();
        }

        void positions(ServerPlayer viewer) {
            if (mutual.isEmpty()) return;
            List<Position> changes=null;
            for (UUID id:mutual) {
                var old=rows.get(id);
                var other=viewer.server.getPlayerList().getPlayer(id);
                boolean show=other!=null && !other.isSpectator() && viewer.level()==other.level() && friends(viewer,other);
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

    private static void linkChanged(ServerPlayer viewer,ServerPlayer other) {
        var watch=watching.get(viewer.getUUID());
        if (watch==null || !valid(viewer) || !watch.rows.containsKey(other.getUUID())) return;
        var changes=new ArrayList<Change>(1);
        watch.update(viewer,PlayerWallet.journal(viewer).getCompound("contacts"),new Profile(other),false,changes);
        watch.send(viewer,false,changes,List.of());
        watch.positions(viewer);
    }

    private static boolean valid(ServerPlayer player) {
        return PlayerWallet.jsonSessionReady(player) && player.isAlive() && !player.isSpectator() && player.containerMenu==player.inventoryMenu;
    }

    @SubscribeEvent public static void tick(TickEvent.ServerTickEvent event) {
        if (event.phase!=TickEvent.Phase.END || watching.isEmpty()) return;
        var server=event.getServer();
        int tick=server.getTickCount();
        if (!rosterDirty && !positionsDirty && tick%20!=0) return;
        long started=Performance.Time.PEOPLE_TICK.start();
        try {
            var profiles=rosterDirty || tick%60==0?sample(server):null;
            rosterDirty=positionsDirty=false;
            for (var it=watching.entrySet().iterator();it.hasNext();) {
                var entry=it.next();
                var viewer=server.getPlayerList().getPlayer(entry.getKey());
                if (viewer==null || !valid(viewer)) { it.remove(); continue; }
                var watch=entry.getValue();
                if (profiles!=null) watch.roster(viewer,profiles,false);
                else watch.send(viewer,false,List.of(),List.of());
                watch.positions(viewer);
            }
        } finally { Performance.Time.PEOPLE_TICK.end(started); }
    }

    @SubscribeEvent public static void login(PlayerEvent.PlayerLoggedInEvent e) {
        if (e.getEntity() instanceof ServerPlayer) rosterDirty=true;
    }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) {
            positionsDirty=true;
            Waypoints.sync(p);
        }
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) {
            watching.remove(p.getUUID());
            rosterDirty=true;
        }
    }
    @SubscribeEvent public static void stop(ServerStoppedEvent e) {
        watching.clear();
        rosterDirty=positionsDirty=false;
    }
}
