package com.makar.utopia.shop;

import net.minecraft.network.FriendlyByteBuf;

import java.util.*;

/** Part of the people stream. Only recipient-specific projections reach this codec. */
public final class SosNetwork {
    public static final int HELPERS=8, CELL=128;
    public enum Reason { MEDICAL, FIRE, SUPPLIES, ESCORT, EVACUATION }
    public enum Access { UNAVAILABLE, FRIENDS, PUBLIC }
    public record Draft(Reason reason,boolean everyone) {}
    public record State(Access access,People.Audience incoming,long readyAt) {}
    public record Card(UUID token,UUID owner,String name,Reason reason,boolean everyone,String comment,
                       long expires,int x,int z,OptionalInt y,boolean responding,List<String> helpers) {
        public boolean exact() { return y.isPresent(); }
    }
    public record Update(long now,State state,List<Card> changes,List<UUID> removed) {}
    private SosNetwork() {}

    static void write(Update update,FriendlyByteBuf b) {
        b.writeLong(update.now);
        b.writeEnum(update.state.access).writeEnum(update.state.incoming).writeLong(update.state.readyAt);
        b.writeVarInt(update.removed.size());
        for (var token:update.removed) b.writeUUID(token);
        b.writeVarInt(update.changes.size());
        for (var card:update.changes) {
            b.writeUUID(card.token).writeUUID(card.owner).writeUtf(card.name,32);
            b.writeEnum(card.reason).writeBoolean(card.everyone);
            b.writeUtf(card.comment,80).writeLong(card.expires);
            b.writeInt(card.x).writeInt(card.z).writeBoolean(card.exact());
            if (card.exact()) b.writeInt(card.y.getAsInt());
            b.writeBoolean(card.responding);
            b.writeVarInt(card.helpers.size());
            for (var name:card.helpers) b.writeUtf(name,32);
        }
    }

    private static int size(FriendlyByteBuf b,int max) {
        int n=b.readVarInt();
        if (n<0 || n>max) throw new IllegalArgumentException("Invalid SOS list");
        return n;
    }

    static Update read(FriendlyByteBuf b) {
        long now=b.readLong();
        var state=new State(b.readEnum(Access.class),b.readEnum(People.Audience.class),b.readLong());
        var removed=new ArrayList<UUID>();
        var tokens=new HashSet<UUID>();
        for (int n=size(b,People.LIMIT);n>0;n--) {
            UUID token=b.readUUID();
            if (!tokens.add(token)) throw new IllegalArgumentException("Duplicate SOS removal");
            removed.add(token);
        }
        var changes=new ArrayList<Card>();
        for (int n=size(b,People.LIMIT);n>0;n--) {
            UUID token=b.readUUID(),owner=b.readUUID();
            String name=b.readUtf(32);
            Reason reason=b.readEnum(Reason.class);
            boolean everyone=b.readBoolean();
            String comment=b.readUtf(80);
            long expires=b.readLong();
            int x=b.readInt(),z=b.readInt();
            var y=b.readBoolean()?OptionalInt.of(b.readInt()):OptionalInt.empty();
            if (!tokens.add(token) || expires<=now || expires-now>300_000L
                    || Math.abs((long)x)>30_000_128 || Math.abs((long)z)>30_000_128
                    || y.isEmpty() && (Math.floorMod(x,CELL)!=CELL/2 || Math.floorMod(z,CELL)!=CELL/2))
                throw new IllegalArgumentException("Invalid SOS card");
            boolean responding=b.readBoolean();
            var helpers=new ArrayList<String>();
            for (int i=size(b,HELPERS);i>0;i--) helpers.add(b.readUtf(32));
            changes.add(new Card(token,owner,name,reason,everyone,comment,expires,x,z,y,responding,List.copyOf(helpers)));
        }
        return new Update(now,state,List.copyOf(changes),List.copyOf(removed));
    }
}
