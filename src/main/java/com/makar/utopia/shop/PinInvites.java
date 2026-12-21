package com.makar.utopia.shop;

import com.makar.utopia.client.PeoplePanel;
import net.minecraft.Util;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.*;

import static com.makar.utopia.shop.People.Result;

/** Pending copies are server-session data. No player objects, chat history or comments are retained. */
public final class PinInvites {
    private static final int LIMIT=16;
    private static final long LIFETIME=300_000L;
    private static SimpleChannel channel;
    private static final Map<UUID,Pending> pending=new HashMap<>();
    private static final Map<UUID,Set<UUID>> byPlayer=new HashMap<>();

    private record Pending(UUID from,UUID to,String dimension,Waypoints.Pin pin,long expires) {}
    public record Offer(UUID token,UUID from,UUID to,String name,String dimension,Waypoints.Pin pin,
                        String comment,boolean notifyRecipient) {}
    private record Removal(UUID token,UUID to) {}
    private PinInvites() {}

    static void register(SimpleChannel wire) {
        channel=wire;
        wire.messageBuilder(Offer.class,7,NetworkDirection.PLAY_TO_CLIENT)
                .encoder((r,b)->{
                    b.writeUUID(r.token).writeUUID(r.from).writeUUID(r.to);
                    b.writeUtf(r.name,32).writeUtf(r.dimension,128);
                    Waypoints.write(r.pin,b);
                    b.writeUtf(r.comment,80).writeBoolean(r.notifyRecipient);
                }).decoder(PinInvites::decode)
                .consumerMainThread((r,c)->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                        ()->()->PeoplePanel.offer(r,c.get().getNetworkManager()))).add();
        wire.messageBuilder(Removal.class,8,NetworkDirection.PLAY_TO_CLIENT)
                .encoder((r,b)->b.writeUUID(r.token).writeUUID(r.to))
                .decoder(b->new Removal(b.readUUID(),b.readUUID()))
                .consumerMainThread((r,c)->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                        ()->()->PeoplePanel.removeOffer(r.token,r.to,c.get().getNetworkManager()))).add();
    }

    private static Offer decode(FriendlyByteBuf b) {
        var offer=new Offer(b.readUUID(),b.readUUID(),b.readUUID(),b.readUtf(32),b.readUtf(128),
                Waypoints.read(b),b.readUtf(80),b.readBoolean());
        if (b.isReadable() || offer.from.equals(offer.to) || offer.pin.visible()) throw new IllegalArgumentException("Invalid pin offer");
        return offer;
    }

    static Result share(ServerPlayer from,ServerPlayer to,UUID key,String comment,boolean notify) {
        if (comment.length()>80 || comment.chars().anyMatch(c->Character.isISOControl(c) || c==167)) return Result.INVALID;
        String dimension=from.level().dimension().location().toString();
        var pin=Waypoints.resolve(from,dimension,key);
        if (pin==null) return Result.PIN_INVALID;
        UUID a=from.getUUID(),b=to.getUUID();
        for (UUID id:List.of(a,b)) {
            var entries=byPlayer.getOrDefault(id,Set.of());
            if (entries.size()>=LIMIT) return Result.PIN_QUEUE;
            for (var token:entries) {
                var old=pending.get(token);
                if (old.from.equals(a) && old.to.equals(b) && old.pin.equals(pin) && old.dimension.equals(dimension))
                    return Result.PIN_PENDING;
            }
        }
        UUID token=UUID.randomUUID();
        pending.put(token,new Pending(a,b,dimension,pin,Util.getMillis()+LIFETIME));
        byPlayer.computeIfAbsent(a,k->new HashSet<>()).add(token);
        byPlayer.computeIfAbsent(b,k->new HashSet<>()).add(token);
        channel.send(PacketDistributor.PLAYER.with(()->to),new Offer(token,a,b,from.getGameProfile().getName(),
                dimension,pin,comment.strip(),notify));
        return Result.OK;
    }

    private static boolean allowed(MinecraftServer server,Pending invite) {
        var players=server.getPlayerList();
        var from=players.getPlayer(invite.from);
        var to=players.getPlayer(invite.to);
        return from!=null && to!=null && PlayerWallet.ready(from) && PlayerWallet.ready(to)
                && PeoplePrivacy.read(to,PlayerWallet.journal(to)).acceptsMessage(
                        PeoplePrivacy.read(from,PlayerWallet.journal(from)));
    }

    static Result decide(ServerPlayer player,UUID sender,UUID token,boolean accept) {
        var invite=pending.get(token);
        if (invite==null || !invite.to.equals(player.getUUID()) || !invite.from.equals(sender)) return Result.PIN_EXPIRED;
        if (Util.getMillis()>=invite.expires || !allowed(player.server,invite)) {
            remove(player.server,token,null);
            return Result.PIN_EXPIRED;
        }
        // Server-thread only. A failed save or a full list leaves the offer retryable until expiry.
        var result=accept?Waypoints.addCopy(player,invite.dimension,invite.pin):Result.OK;
        if (result==Result.OK || result==Result.PIN_INVALID) remove(player.server,token,null);
        return result;
    }

    private static void remove(MinecraftServer server,UUID token,UUID leaving) {
        var invite=pending.remove(token);
        if (invite==null) return;
        for (UUID id:List.of(invite.from,invite.to)) {
            var set=byPlayer.get(id);
            set.remove(token);
            if (set.isEmpty()) byPlayer.remove(id);
        }
        var recipient=server.getPlayerList().getPlayer(invite.to);
        if (recipient!=null && !invite.to.equals(leaving))
            channel.send(PacketDistributor.PLAYER.with(()->recipient),new Removal(token,invite.to));
    }

    static void changed(ServerPlayer p,boolean leaving) {
        var tokens=byPlayer.get(p.getUUID());
        if (tokens==null) return;
        for (UUID token:List.copyOf(tokens)) {
            if (leaving || !allowed(p.server,pending.get(token))) remove(p.server,token,leaving?p.getUUID():null);
        }
    }

    static void expire(MinecraftServer server) {
        if (pending.isEmpty()) return;
        long now=Util.getMillis();
        var expired=pending.entrySet().stream().filter(e->now>=e.getValue().expires).map(Map.Entry::getKey).toList();
        for (UUID id:expired) remove(server,id,null);
    }

    static void clear() { pending.clear(); byPlayer.clear(); }
}
