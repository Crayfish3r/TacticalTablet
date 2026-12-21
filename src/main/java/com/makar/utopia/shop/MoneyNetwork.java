package com.makar.utopia.shop;

import com.makar.utopia.persistence.player.PaymentHistory;
import net.minecraft.network.FriendlyByteBuf;

import java.util.*;

/** Private portion of the People stream. Balances continue to use the existing self row. */
public final class MoneyNetwork {
    public static final int CAP=8;
    public enum Mode { LEGACY, DISABLED, UNAVAILABLE, ENABLED }
    public record Offer(UUID token,UUID peer,String name,long cents,String comment,long expires) {}
    public record Receipt(UUID id,long time,String name,boolean incoming,long cents,String comment) {}
    public record View(Mode mode,People.Audience incoming,List<Offer> requests,List<Receipt> history) {}
    public record Update(long now,View view) {}
    private MoneyNetwork() {}

    static void offer(FriendlyByteBuf b,Offer o) {
        b.writeUUID(o.token).writeUUID(o.peer).writeUtf(o.name,16);
        b.writeLong(o.cents);
        b.writeUtf(o.comment,80).writeLong(o.expires);
    }

    static Offer offer(FriendlyByteBuf b) {
        var o=new Offer(b.readUUID(),b.readUUID(),b.readUtf(16),b.readLong(),b.readUtf(80),b.readLong());
        if(!PaymentHistory.valid(o.cents,o.comment) || o.expires<=0)throw new IllegalArgumentException("Invalid payment offer");
        return o;
    }

    static void write(FriendlyByteBuf b,Update u) {
        b.writeLong(u.now);
        var v=u.view;
        b.writeEnum(v.mode).writeEnum(v.incoming).writeVarInt(v.requests.size());
        for(var request:v.requests)offer(b,request);
        b.writeVarInt(v.history.size());
        for(var r:v.history) {
            b.writeUUID(r.id).writeLong(r.time);
            b.writeUtf(r.name,16).writeBoolean(r.incoming);
            b.writeLong(r.cents);
            b.writeUtf(r.comment,80);
        }
    }

    private static int size(FriendlyByteBuf b,int max) {
        int n=b.readVarInt();
        if(n<0 || n>max)throw new IllegalArgumentException("Invalid payment list size");
        return n;
    }

    static Update read(FriendlyByteBuf b) {
        long now=b.readLong();
        var mode=b.readEnum(Mode.class);
        var incoming=b.readEnum(People.Audience.class);
        var requests=new ArrayList<Offer>();
        var history=new ArrayList<Receipt>();
        var ids=new HashSet<UUID>();
        for(int n=size(b,CAP);n>0;n--) {
            var o=offer(b);
            if(!ids.add(o.token) || o.expires<=now || o.expires-now>300_000L)
                throw new IllegalArgumentException("Invalid money request");
            requests.add(o);
        }
        for(int n=size(b,PaymentHistory.LIMIT);n>0;n--) {
            var r=new Receipt(b.readUUID(),b.readLong(),b.readUtf(16),b.readBoolean(),b.readLong(),b.readUtf(80));
            if(!ids.add(r.id) || r.time<=0 || !PaymentHistory.valid(r.cents,r.comment))
                throw new IllegalArgumentException("Invalid payment receipt");
            history.add(r);
        }
        return new Update(now,new View(mode,incoming,List.copyOf(requests),List.copyOf(history)));
    }
}
