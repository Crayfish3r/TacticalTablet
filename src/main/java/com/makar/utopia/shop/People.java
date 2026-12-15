package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.client.PeoplePanel;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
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
    private static final net.minecraftforge.network.simple.SimpleChannel CHANNEL=NetworkRegistry.newSimpleChannel(
            ResourceLocation.fromNamespaceAndPath("utopia","people"),()->"2","2"::equals,"2"::equals);
    private static final Map<UUID,Long> cooldown=new HashMap<>();
    private static final Set<UUID> watching=new HashSet<>();
    private static final int LIMIT=128;
    public enum Action { OPEN, CLOSE, REQUEST, REMOVE, MESSAGE }
    public record Request(Action action,UUID target,String text) {}
    public record Row(UUID id,String name,int completed,long cents,int ping,boolean sent,boolean received,
                      boolean visible,int x,int z) {}
    private record ListPacket(List<Row> rows,int loads) {}
    public record Message(UUID from,UUID to,String name,String text) {}
    private People() {}

    public static void register() {
        Waypoints.register(CHANNEL);
        CHANNEL.messageBuilder(Request.class,0,NetworkDirection.PLAY_TO_SERVER)
                .encoder((r,b)->{b.writeEnum(r.action); b.writeUUID(r.target); b.writeUtf(r.text,180);})
                .decoder(b->new Request(b.readEnum(Action.class),b.readUUID(),b.readUtf(180)))
                .consumerMainThread((r,c)->handle(c.get().getSender(),r)).add();
        CHANNEL.messageBuilder(ListPacket.class,1,NetworkDirection.PLAY_TO_CLIENT)
                .encoder(People::encode).decoder(People::decode)
                .consumerMainThread((r,c)->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->PeoplePanel.update(r.rows,r.loads))).add();
        CHANNEL.messageBuilder(Message.class,2,NetworkDirection.PLAY_TO_CLIENT)
                .encoder((m,b)->{b.writeUUID(m.from);b.writeUUID(m.to);b.writeUtf(m.name,32);b.writeUtf(m.text,180);})
                .decoder(b->new Message(b.readUUID(),b.readUUID(),b.readUtf(32),b.readUtf(180)))
                .consumerMainThread((m,c)->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->PeoplePanel.receive(m))).add();
    }

    private static void encode(ListPacket list,FriendlyByteBuf b) {
        b.writeByte(list.loads);
        b.writeVarInt(list.rows.size());
        for (Row r:list.rows) {
            b.writeUUID(r.id); b.writeUtf(r.name,32); b.writeVarInt(r.completed);
            b.writeVarLong(r.cents); b.writeVarInt(r.ping);
            b.writeBoolean(r.sent); b.writeBoolean(r.received); b.writeBoolean(r.visible);
            if (r.visible) { b.writeInt(r.x); b.writeInt(r.z); }
        }
    }

    private static ListPacket decode(FriendlyByteBuf b) {
        int loads=b.readUnsignedByte();
        if (loads>3) throw new IllegalArgumentException("Invalid load count");
        int n=b.readVarInt();
        if (n<0 || n>LIMIT) throw new IllegalArgumentException("Invalid roster");
        var rows=new ArrayList<Row>();
        for (int i=0;i<n;i++) {
            UUID id=b.readUUID();
            String name=b.readUtf(32);
            int quests=b.readVarInt();
            long money=b.readVarLong();
            int ping=b.readVarInt();
            boolean sent=b.readBoolean(),received=b.readBoolean(),visible=b.readBoolean();
            rows.add(new Row(id,name,quests,money,ping,sent,received,visible,visible?b.readInt():0,visible?b.readInt():0));
        }
        return new ListPacket(List.copyOf(rows),loads);
    }

    public static void send(Action a,UUID id,String text) { CHANNEL.sendToServer(new Request(a,id,text)); }

    private static boolean wants(ServerPlayer p,ServerPlayer other) {
        return PlayerWallet.journal(p).getCompound("contacts").getBoolean(other.getStringUUID());
    }
    public static boolean friends(ServerPlayer a,ServerPlayer b) {
        return a!=b && wants(a,b) && wants(b,a);
    }

    private static void handle(ServerPlayer p,Request r) {
        if (p==null) return;
        var id=p.getUUID();
        if (r.action==Action.CLOSE) { watching.remove(id); return; }
        if (!p.isAlive() || p.isSpectator() || p.containerMenu!=p.inventoryMenu) return;
        long tick=p.server.overworld().getGameTime();
        if (r.action==Action.OPEN) {
            if (watching.add(id) && tick>=cooldown.getOrDefault(id,0L)) {
                publish(p);
                Waypoints.sync(p);
                cooldown.put(id,tick+2);
            }
            return;
        }
        if (!watching.contains(id)) return;
        if (tick<cooldown.getOrDefault(id,0L)) {
            if (r.action==Action.MESSAGE) p.displayClientMessage(Component.literal("Слишком часто • сообщение не отправлено"),true);
            return;
        }
        cooldown.put(id,tick+6);
        ServerPlayer other=p.server.getPlayerList().getPlayer(r.target);
        if (other==null || p==other) return;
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
            contacts.putBoolean(other.getStringUUID(),true);
        } else contacts.remove(other.getStringUUID());
        j.put("contacts",contacts);
        if (!PlayerWallet.commit(p,Map.of(),PlayerWallet.balance(p),j)) {
            p.sendSystemMessage(Component.literal("Не удалось сохранить контакты"));
            return;
        }
        publish(p);
        if (watching.contains(other.getUUID())) publish(other);
        if (invite) other.sendSystemMessage(Component.literal(p.getGameProfile().getName()+
                (friends(p,other)?" • Теперь вы друзья":" • Запрос в друзья. Tab → Игроки")));
    }

    static boolean viewing(ServerPlayer p) { return watching.contains(p.getUUID()); }

    static int contracts(net.minecraft.nbt.CompoundTag j) {
        if (j.contains("completedCount")) return j.getInt("completedCount");
        return (int)j.getAllKeys().stream().filter(k->k.startsWith("done_") && !DeliveryRules.IDS.contains(k.substring(5))
                && !j.getBoolean("kept_"+k.substring(5))).count();
    }

    private static int completed(net.minecraft.nbt.CompoundTag j) {
        var story=Delivery.stage(j);
        int count=story==DeliveryRules.Stage.END?4:story.chapter()-1;
        var trust=j.getCompound(TrustStory.KEY);
        for (var episode:TrustStory.ALL) if (trust.getBoolean(episode.id())) count++;
        return (int)Math.min(Integer.MAX_VALUE,(long)count+contracts(j));
    }

    private static void publish(ServerPlayer viewer) {
        var rows=new ArrayList<Row>();
        for (var p:viewer.server.getPlayerList().getPlayers()) {
            boolean sent=wants(viewer,p),received=wants(p,viewer);
            boolean visible=sent && received && p.level()==viewer.level() && !p.isSpectator();
            rows.add(new Row(p.getUUID(),p.getGameProfile().getName(),completed(PlayerWallet.journal(p)),
                    PlayerWallet.balance(p),p.latency,sent,received,visible,visible?p.getBlockX():0,visible?p.getBlockZ():0));
            if (rows.size()==LIMIT) break;
        }
        CHANNEL.send(PacketDistributor.PLAYER.with(()->viewer),new ListPacket(rows,Shipment.carried(viewer)));
    }

    @SubscribeEvent public static void tick(TickEvent.PlayerTickEvent e) {
        if (e.phase==TickEvent.Phase.END && e.player instanceof ServerPlayer p && p.tickCount%20==0
                && watching.contains(p.getUUID())) {
            if (!p.isAlive() || p.isSpectator() || p.containerMenu!=p.inventoryMenu) watching.remove(p.getUUID());
            else publish(p);
        }
    }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) Waypoints.sync(p);
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) { watching.remove(p.getUUID()); cooldown.remove(p.getUUID()); }
    }
    @SubscribeEvent public static void stop(ServerStoppedEvent e) { watching.clear(); cooldown.clear(); }
}
