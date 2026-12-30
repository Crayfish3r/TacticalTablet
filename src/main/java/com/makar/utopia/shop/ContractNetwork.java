package com.makar.utopia.shop;

import com.makar.utopia.client.ContractPanel;
import com.makar.utopia.Performance;
import com.makar.utopia.network.RequestLimits;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.ArrayList;
import java.util.List;

public final class ContractNetwork {
    private static final String VERSION="5";
    // Up to 96 configured jobs, built-ins and separate story, trust and event cards.
    // A preview replaces a catalogue entry, never duplicates it.
    private static final int MAX_CARDS=128, MAX_LINES=8;
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            ResourceLocation.fromNamespaceAndPath("utopia","contracts"), () -> VERSION, VERSION::equals, VERSION::equals);

    public enum Action { OPEN, TAKE, CANCEL, CLAIM, TRACK }
    public enum Status { OFFER, ACTIVE, READY, DONE, LOCKED }

    public static int categoryBit(int trader,QuestType type) {
        return 1 << (trader*2+(type==QuestType.HARD?1:0));
    }
    public record Request(Action action, String id, long revision) {}
    public record Card(String id, int trader, String title, String brief, int chapter, Status status, int step,
                       List<String> lines, String reward, long expires, boolean tracked, int x, int z, int radius,
                       long attempt,String cancellation) {
        public Card {
            if (lines.isEmpty() || lines.size()>MAX_LINES || trader<0 || trader>=3 || step<0 || step>lines.size())
                throw new IllegalArgumentException("Invalid contract card");
            if (status==Status.LOCKED && (chapter!=0 || step!=0 || tracked || x!=0 || z!=0 || radius!=0
                    || expires!=0 || attempt!=0 || !cancellation.isEmpty() || lines.size()!=2
                    || QuestType.of(id)!=QuestType.RARE && QuestType.of(id)!=QuestType.HARD))
                throw new IllegalArgumentException("Invalid preview");
        }
        public Card(String id,int trader,String title,String brief,int chapter,Status status,int step,
                    List<String> lines,String reward,long expires,boolean tracked,int x,int z,int radius) {
            this(id,trader,title,brief,chapter,status,step,lines,reward,expires,tracked,x,z,radius,0,"");
        }
        Card withAttempt(long token,String preview) {
            return new Card(id,trader,title,brief,chapter,status,step,lines,reward,expires,tracked,x,z,radius,token,preview);
        }
    }
    public record Board(long revision, List<Integer> reps, List<Card> cards, String notice, long now,
                        List<Long> nextOffers,int rotationGaps) {
        public Board {
            if (cards.size()>MAX_CARDS || reps.size()!=3 || (rotationGaps & ~63)!=0)
                throw new IllegalArgumentException("Invalid contract board");
            nextOffers=List.copyOf(nextOffers);
            if (nextOffers.size()!=3 || nextOffers.stream().anyMatch(at->at<now || at-now>ContractBook.ROTATION))
                throw new IllegalArgumentException("Invalid offer refresh times");
        }
        public Board(long revision,List<Integer> reps,List<Card> cards,String notice,long now,List<Long> nextOffers) {
            this(revision,reps,cards,notice,now,nextOffers,0);
        }
        public Board(long revision,List<Integer> reps,List<Card> cards,String notice,long now) {
            this(revision,reps,cards,notice,now,List.of(ContractBook.rotationEnd(ContractBook.rotationAt(now)),
                    ContractBook.rotationEnd(ContractBook.rotationAt(now)),ContractBook.rotationEnd(ContractBook.rotationAt(now))));
        }
    }

    private ContractNetwork() {}

    public static void register() {
        CHANNEL.messageBuilder(Request.class, 0, NetworkDirection.PLAY_TO_SERVER)
                .encoder((r,b) -> { b.writeEnum(r.action); b.writeUtf(r.id,32); b.writeLong(r.revision); })
                .decoder(b -> new Request(b.readEnum(Action.class), b.readUtf(32), b.readLong()))
                .consumerMainThread((r,c) -> {
                    var p = c.get().getSender();
                    var category=switch (r.action) {
                        case OPEN -> RequestLimits.Action.BOARD_OPEN;
                        case TRACK -> RequestLimits.Action.TRACK;
                        default -> RequestLimits.Action.CONTRACT;
                    };
                    if (RequestLimits.allow(p,category)) {
                        long started=Performance.Time.CONTRACT_REQUEST.start();
                        try { Contracts.request(p,r); }
                        finally { Performance.Time.CONTRACT_REQUEST.end(started); }
                    }
                }).add();
        CHANNEL.messageBuilder(Board.class, 1, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(Performance.measurePayload(Performance.Snapshot.CONTRACTS, ContractNetwork::write)).decoder(ContractNetwork::read)
                .consumerMainThread((b,c) -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                        () -> () -> ContractPanel.receive(b))).add();
    }

    public static void request(Action action, String id, long revision) {
        CHANNEL.sendToServer(new Request(action,id,revision));
    }

    static void send(ServerPlayer player, Board data) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), data);
        Performance.Snapshot.CONTRACTS.sent();
    }

    private static void write(Board data, FriendlyByteBuf b) {
        b.writeLong(data.revision);
        for (int rep : data.reps) b.writeVarInt(rep);
        b.writeVarInt(data.cards.size());
        for (Card c : data.cards) {
            b.writeUtf(c.id,32).writeByte(c.trader);
            b.writeUtf(c.title,48).writeUtf(c.brief,180).writeVarInt(c.chapter).writeEnum(c.status);
            b.writeVarInt(c.step).writeVarInt(c.lines.size());
            for (String line : c.lines) b.writeUtf(line,128);
            b.writeUtf(c.reward,160).writeLong(c.expires);
            b.writeBoolean(c.tracked);
            b.writeInt(c.x).writeInt(c.z).writeInt(c.radius);
            b.writeLong(c.attempt);
            b.writeUtf(c.cancellation,256);
        }
        b.writeUtf(data.notice,160).writeLong(data.now);
        for (long at:data.nextOffers) b.writeLong(at);
        b.writeByte(data.rotationGaps);
    }

    private static Board read(FriendlyByteBuf b) {
        long version = b.readLong();
        var reps = List.of(b.readVarInt(),b.readVarInt(),b.readVarInt());
        int count = b.readVarInt();
        if (count < 0 || count > MAX_CARDS) throw new IllegalArgumentException("Invalid contract count");
        var cards = new ArrayList<Card>();
        for (int i=0; i<count; i++) {
            String id = b.readUtf(32);
            int trader = b.readUnsignedByte();
            String title = b.readUtf(48);
            String brief = b.readUtf(180);
            int chapter = b.readVarInt();
            Status status = b.readEnum(Status.class);
            int step = b.readVarInt(), size = b.readVarInt();
            if (size < 1 || size > MAX_LINES || trader >= 3 || step < 0 || step > size)
                throw new IllegalArgumentException("Invalid contract card");
            var lines = new ArrayList<String>();
            for (int j=0; j<size; j++) lines.add(b.readUtf(128));
            cards.add(new Card(id,trader,title,brief,chapter,status,step,List.copyOf(lines),b.readUtf(160),
                    b.readLong(),b.readBoolean(),b.readInt(),b.readInt(),b.readInt(),b.readLong(),b.readUtf(256)));
        }
        String notice=b.readUtf(160); long now=b.readLong();
        return new Board(version,reps,List.copyOf(cards),notice,now,List.of(b.readLong(),b.readLong(),b.readLong()),b.readUnsignedByte());
    }
}
