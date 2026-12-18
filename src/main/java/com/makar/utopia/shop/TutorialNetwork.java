package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.client.TutorialClient;
import com.makar.utopia.network.RequestLimits;
import com.makar.utopia.tutorial.TutorialRules;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/** Cosmetic observations and validated waypoint arrival. Cannot grant items, money, reputation or quest progress. */
public final class TutorialNetwork {
    private static final String VERSION="2";
    private static final SimpleChannel CHANNEL=NetworkRegistry.newSimpleChannel(
            ResourceLocation.fromNamespaceAndPath(Utopia.MOD_ID,"tutorial"),()->VERSION,VERSION::equals,VERSION::equals);
    private record Request(int observed) {}
    private record Arrival() {}
    public record Snapshot(String dimension,boolean available,boolean enabled,int done) {}
    private TutorialNetwork() {}
    public static void register() {
        CHANNEL.messageBuilder(Request.class,0,NetworkDirection.PLAY_TO_SERVER)
                .encoder((r,b)->b.writeVarInt(r.observed()))
                .decoder(b->new Request(b.readVarInt()))
                .consumerMainThread((r,c)->{
                    var p=c.get().getSender();
                    if (p==null || !TutorialRules.validClient(r.observed())
                            || !RequestLimits.allow(p,RequestLimits.Action.TUTORIAL)) return;
                    TutorialService.receive(p,r.observed());
                }).add();
        CHANNEL.messageBuilder(Snapshot.class,1,NetworkDirection.PLAY_TO_CLIENT)
                .encoder((s,b)->{b.writeUtf(s.dimension(),128); b.writeBoolean(s.available());
                    b.writeBoolean(s.enabled()); b.writeVarInt(s.done());})
                .decoder(b->{
                    var s=new Snapshot(b.readUtf(128),b.readBoolean(),b.readBoolean(),b.readVarInt());
                    if (!TutorialRules.validSnapshot(s.done()) || !s.available() && (s.enabled() || s.done()!=0))
                        throw new IllegalArgumentException("Invalid tutorial snapshot");
                    return s;
                })
                .consumerMainThread((s,c)->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->TutorialClient.accept(s))).add();
        CHANNEL.messageBuilder(Arrival.class,2,NetworkDirection.PLAY_TO_SERVER)
                .encoder((r,b)->{}).decoder(b->{
                    if (b.readableBytes()!=0) throw new IllegalArgumentException("Invalid arrival request");
                    return new Arrival();
                }).consumerMainThread((r,c)->{
                    var p=c.get().getSender();
                    if (p!=null && RequestLimits.allow(p,RequestLimits.Action.TUTORIAL)) Waypoints.arrived(p);
                }).add();
    }
    public static void arrived() { CHANNEL.sendToServer(new Arrival()); }
    public static void request(int observed) { CHANNEL.sendToServer(new Request(observed)); }
    static void send(ServerPlayer p,boolean available,boolean enabled,int done) {
        CHANNEL.send(PacketDistributor.PLAYER.with(()->p),new Snapshot(p.level().dimension().location().toString(),available,enabled,done));
    }
}
