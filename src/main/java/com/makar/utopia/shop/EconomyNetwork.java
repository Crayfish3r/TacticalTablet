package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.client.MarketPanel;
import com.makar.utopia.network.RequestLimits;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import java.util.*;

/** Separate, read-only tablet channel. No wallets, player identifiers or original NBT cross it. */
public final class EconomyNetwork {
    private static final String VERSION="1";
    private static final int MAX_ROWS=256, MAX_HISTORY=12, MAX_STOCK=1_000_000;
    private static final SimpleChannel CHANNEL=NetworkRegistry.newSimpleChannel(
            ResourceLocation.fromNamespaceAndPath(Utopia.MOD_ID,"economy"),()->VERSION,VERSION::equals,VERSION::equals);
    public record Request(int station,long nonce) {}
    public record Point(long at,long cents) {}
    public record Row(String sku,String label,int pack,int shelf,int generic,int used,int pending,int normal,int capacity,
                      int planned,int intakeMinutes,int supplyMinutes,boolean delayed,boolean resale,long ask,long bid,List<Point> history) {
        public Row { history=List.copyOf(history); }
    }
    public record Brief(int station,long nonce,long at,long since,List<Row> rows) {
        public Brief { rows=List.copyOf(rows); }
    }
    private EconomyNetwork() {}
    public static void register() {
        CHANNEL.messageBuilder(Request.class,0,NetworkDirection.PLAY_TO_SERVER)
                .encoder((r,b)->{b.writeVarInt(r.station());b.writeVarLong(r.nonce());})
                .decoder(b->new Request(b.readVarInt(),b.readVarLong()))
                .consumerMainThread((r,c)->{
                    var p=c.get().getSender();
                    if (p==null || r.station()<0 || r.station()>2 || r.nonce()<=0
                            || !RequestLimits.allow(p,RequestLimits.Action.ECONOMY)
                            || !Contracts.eligible(p) || !People.viewing(p) || p.containerMenu!=p.inventoryMenu) return;
                    var view=Market.infoBrief(Shop.Station.values()[r.station()],r.nonce());
                    if (view!=null) CHANNEL.send(PacketDistributor.PLAYER.with(()->p),view);
                }).add();
        CHANNEL.messageBuilder(Brief.class,1,NetworkDirection.PLAY_TO_CLIENT)
                .encoder(EconomyNetwork::encode).decoder(EconomyNetwork::decode)
                .consumerMainThread((r,c)->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->MarketPanel.accept(r))).add();
    }
    public static void request(int station,long nonce) { CHANNEL.sendToServer(new Request(station,nonce)); }
    static void encode(Brief v,FriendlyByteBuf b) {
        b.writeVarInt(v.station()); b.writeVarLong(v.nonce()); b.writeLong(v.at()); b.writeLong(v.since()); b.writeVarInt(v.rows().size());
        for (var r:v.rows()) {
            b.writeUtf(r.sku(),512).writeUtf(r.label(),256).writeVarInt(r.pack()).writeVarInt(r.shelf())
                    .writeVarInt(r.generic()).writeVarInt(r.used()).writeVarInt(r.pending()).writeVarInt(r.normal()).writeVarInt(r.capacity())
                    .writeVarInt(r.planned()).writeVarInt(r.intakeMinutes()).writeVarInt(r.supplyMinutes())
                    ;
            b.writeBoolean(r.delayed()); b.writeBoolean(r.resale()); b.writeVarLong(r.ask()); b.writeVarLong(r.bid()); b.writeVarInt(r.history().size());
            for (var point:r.history()) { b.writeLong(point.at()); b.writeVarLong(point.cents()); }
        }
    }
    static Brief decode(FriendlyByteBuf b) {
        int station=b.readVarInt(); long nonce=b.readVarLong(),at=b.readLong(),since=b.readLong(); int n=b.readVarInt();
        if (station<0 || station>2 || nonce<=0 || at<=0 || since<=0 || n<0 || n>MAX_ROWS)
            throw new IllegalArgumentException("Invalid economy brief");
        String prefix=List.of("HILL/","MEDICAL/","MARKET/").get(station);
        var rows=new ArrayList<Row>(n); var keys=new HashSet<String>();
        for (int i=0;i<n;i++) {
            String sku=b.readUtf(512),label=b.readUtf(256); int pack=b.readVarInt(),shelf=b.readVarInt(),generic=b.readVarInt(),used=b.readVarInt();
            int pending=b.readVarInt(),normal=b.readVarInt(),capacity=b.readVarInt(),planned=b.readVarInt(),intake=b.readVarInt(),supply=b.readVarInt();
            boolean delayed=b.readBoolean(),resale=b.readBoolean(); long ask=b.readVarLong(),bid=b.readVarLong(); int count=b.readVarInt();
            if (!sku.startsWith(prefix) || !keys.add(sku) || label.isBlank() || pack<1 || pack>64 || shelf<0 || shelf>MAX_STOCK
                    || generic<0 || used<0 || (long)generic+used!=shelf || pending<0 || (long)shelf+pending>MAX_STOCK
                    || normal<pack || capacity<normal || capacity>4096 || planned<0 || planned>MAX_STOCK || intake<0 || intake>525600
                    || supply<0 || supply>525600 || pending==0 && intake!=0 || planned==0 && (supply!=0 || delayed)
                    || ask<=0 || bid<0 || count<0 || count>MAX_HISTORY) throw new IllegalArgumentException("Invalid economy row");
            var history=new ArrayList<Point>(count); long previous=0;
            for (int j=0;j<count;j++) {
                long stamp=b.readLong(),price=b.readVarLong();
                if (stamp<=previous || stamp>at || price<=0 || stamp<at-24*InfoStats.HOUR)
                    throw new IllegalArgumentException("Invalid price observation");
                history.add(new Point(stamp,price)); previous=stamp;
            }
            rows.add(new Row(sku,label,pack,shelf,generic,used,pending,normal,capacity,planned,intake,supply,delayed,resale,ask,bid,history));
        }
        return new Brief(station,nonce,at,since,rows);
    }
}
