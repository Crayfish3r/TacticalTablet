package com.makar.utopia.shop;

import com.makar.utopia.Performance;

import com.makar.utopia.Utopia;
import com.makar.utopia.client.StoryClient;
import com.makar.utopia.network.RequestLimits;
import com.makar.utopia.tutorial.StoryRules;
import com.makar.utopia.tutorial.StoryRules.Phase;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import java.util.UUID;

/** A bounded, personal presentation channel. Clients never supply loot, coordinates or money. */
public final class StoryNetwork {
    private static final String VERSION="3";
    private static final SimpleChannel CHANNEL=NetworkRegistry.newSimpleChannel(
            ResourceLocation.fromNamespaceAndPath(Utopia.MOD_ID,"story055"),()->VERSION,VERSION::equals,VERSION::equals);
    public enum Guide { NONE, BODYAN, DOC, TOOL, PARCEL, SAMPLE, CHOICE, BOTTLE }
    public record Snapshot(String dimension,Phase phase,UUID token,int remaining,boolean warned,boolean onboarding,UUID completion,
                           boolean welcome,boolean capital,Guide guide) {}
    private record Sync() {}
    private record Use(Phase phase,UUID token) {}
    private record CompletionAck(UUID token) {}
    private record WelcomeAck(UUID token) {}
    private StoryNetwork() {}
    public static void register() {
        CHANNEL.messageBuilder(Snapshot.class,0,NetworkDirection.PLAY_TO_CLIENT)
                .encoder(Performance.measurePayload(Performance.Snapshot.STORY, (r,b)->{
                    b.writeUtf(r.dimension(),128);
                    b.writeByte(r.phase().ordinal());
                    b.writeUUID(r.token());
                    b.writeVarInt(r.remaining());
                    b.writeBoolean(r.warned());
                    b.writeBoolean(r.onboarding());
                    b.writeUUID(r.completion());
                    b.writeBoolean(r.welcome()); b.writeBoolean(r.capital()); b.writeEnum(r.guide());
                }))
                .decoder(b->{
                    var r=new Snapshot(b.readUtf(128),Phase.decode(b.readUnsignedByte()),b.readUUID(),b.readVarInt(),b.readBoolean(),b.readBoolean(),b.readUUID(),
                            b.readBoolean(),b.readBoolean(),b.readEnum(Guide.class));
                    if (r.welcome() && (!r.onboarding() || r.phase()!=Phase.INTRO || NewPlayerExperience.NONE.equals(r.token())))
                        throw new IllegalArgumentException("Invalid welcome state");
                    if (r.remaining()<0 || r.remaining()>StoryRules.DROP_TICKS*50) throw new IllegalArgumentException("Invalid story timer");
                    if (!NewPlayerExperience.NONE.equals(r.completion()) && (r.onboarding() || r.phase()!=Phase.DONE && r.phase()!=Phase.LEGACY))
                        throw new IllegalArgumentException("Invalid completion state");
                    if (b.readableBytes()!=0) throw new IllegalArgumentException("Trailing story snapshot data");
                    return r;
                }).consumerMainThread((r,c)->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->StoryClient.accept(r))).add();
        CHANNEL.messageBuilder(Sync.class,1,NetworkDirection.PLAY_TO_SERVER)
                .encoder((r,b)->{}).decoder(b->{if(b.readableBytes()!=0) throw new IllegalArgumentException("Invalid story sync");return new Sync();})
                .consumerMainThread((r,c)->{
                    var p=c.get().getSender();
                    if (p!=null && RequestLimits.allow(p,RequestLimits.Action.STORY)) StoryRework.sync(p,true);
                }).add();
        CHANNEL.messageBuilder(Use.class,2,NetworkDirection.PLAY_TO_SERVER)
                .encoder((r,b)->{
                    b.writeByte(r.phase().ordinal());
                    b.writeUUID(r.token());
                })
                .decoder(b->new Use(Phase.decode(b.readUnsignedByte()),b.readUUID()))
                .consumerMainThread((r,c)->{
                    var p=c.get().getSender();
                    if (p!=null && r.phase().crate() && RequestLimits.allow(p,RequestLimits.Action.STORY)) StoryRework.use(p,r.phase(),r.token());
                }).add();
        CHANNEL.messageBuilder(CompletionAck.class,3,NetworkDirection.PLAY_TO_SERVER)
                .encoder((r,b)->b.writeUUID(r.token()))
                .decoder(b->{
                    UUID token=b.readUUID();
                    if (b.readableBytes()!=0) throw new IllegalArgumentException("Invalid completion ACK");
                    return new CompletionAck(token);
                }).consumerMainThread((r,c)->{
                    var p=c.get().getSender();
                    if (p!=null && RequestLimits.allow(p,RequestLimits.Action.STORY)) NewPlayerExperience.acknowledge(p,r.token());
                }).add();
        CHANNEL.messageBuilder(WelcomeAck.class,4,NetworkDirection.PLAY_TO_SERVER)
                .encoder((r,b)->b.writeUUID(r.token()))
                .decoder(b->{ UUID token=b.readUUID(); if (b.readableBytes()!=0) throw new IllegalArgumentException("Invalid welcome ACK"); return new WelcomeAck(token); })
                .consumerMainThread((r,c)->{
                    var p=c.get().getSender();
                    if (p!=null && RequestLimits.allow(p,RequestLimits.Action.STORY)) NewPlayerExperience.begin(p,r.token());
                }).add();
    }
    public static void request() { CHANNEL.sendToServer(new Sync()); }
    public static void confirmCompletion(UUID token) { CHANNEL.sendToServer(new CompletionAck(token)); }
    public static void confirmWelcome(UUID token) { CHANNEL.sendToServer(new WelcomeAck(token)); }
    public static void use(Phase phase,UUID token) { CHANNEL.sendToServer(new Use(phase,token)); }
    static void send(ServerPlayer p,Snapshot packet) { CHANNEL.send(PacketDistributor.PLAYER.with(()->p),packet); Performance.Snapshot.STORY.sent(); }
}
