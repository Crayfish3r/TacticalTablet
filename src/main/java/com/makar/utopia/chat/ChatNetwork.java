package com.makar.utopia.chat;

import com.makar.utopia.shop.PersistenceRuntime;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ServerboundChatPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

/** Independent wire: no existing packet ID or codec changes. The only payload is two longs.
 * Not a chat transport, never accepts a sender, text, recipient list or coordinates. */
public final class ChatNetwork {
    private static final String VERSION = "1";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            ResourceLocation.fromNamespaceAndPath("utopia", "chat"), () -> VERSION, VERSION::equals, VERSION::equals);
    public interface RouteReceiver { void utopia$offerGlobal(ChatRouteBook.PacketKey key); }
    private ChatNetwork() {}

    public static void register() {
        CHANNEL.messageBuilder(ChatRouteBook.PacketKey.class, 0, NetworkDirection.PLAY_TO_SERVER)
                .encoder((key, buf) -> buf.writeLong(key.timestampMillis()).writeLong(key.salt()))
                .decoder(ChatNetwork::decode)
                .consumerMainThread((key, context) -> {
                    var p = context.get().getSender();
                    if (p == null || p instanceof FakePlayer || !p.server.isSameThread()
                            || p.server.getPlayerList().getPlayer(p.getUUID()) != p
                            || p.connection == null || context.get().getNetworkManager().getPacketListener() != p.connection
                            || !PersistenceRuntime.sessionReady(p)) return;
                    if (p.connection instanceof RouteReceiver receiver) receiver.utopia$offerGlobal(key);
                }).add();
    }
    private static ChatRouteBook.PacketKey decode(FriendlyByteBuf buf) {
        if (buf.readableBytes() != 16) throw new IllegalArgumentException("Invalid chat channel intent size");
        return new ChatRouteBook.PacketKey(buf.readLong(), buf.readLong());
    }
    public static boolean available(Connection connection) {
        return connection != null && connection.isConnected() && CHANNEL.isRemotePresent(connection);
    }
    /** Called immediately before the exact vanilla chat packet is sent over this connection. */
    public static void markGlobal(Connection connection, ServerboundChatPacket packet) {
        if (available(connection)) CHANNEL.sendTo(key(packet), connection, NetworkDirection.PLAY_TO_SERVER);
    }
    public static ChatRouteBook.PacketKey key(ServerboundChatPacket packet) {
        return new ChatRouteBook.PacketKey(packet.timeStamp().toEpochMilli(), packet.salt());
    }
}
