package com.makar.utopia.compat.mixin.chat;

import com.makar.utopia.chat.ChatNetwork;
import com.makar.utopia.chat.ChatMode;
import com.makar.utopia.shop.PersistenceRuntime;
import com.makar.utopia.chat.ChatRouteBook;
import com.makar.utopia.chat.ChatService;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.LastSeenMessages;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.network.protocol.game.ServerboundChatPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** No refmap in this project: exact official and SRG alternatives, required one each. */
@Mixin(value = ServerGamePacketListenerImpl.class, remap = false)
abstract class ServerChatRouteMixin implements ChatNetwork.RouteReceiver {
    @Unique private final ChatRouteBook utopia$routes = new ChatRouteBook();

    @Override public void utopia$offerGlobal(ChatRouteBook.PacketKey key) {
        utopia$routes.offer(key, System.nanoTime());
    }
    @Inject(method = {
            "getSignedMessage(Lnet/minecraft/network/protocol/game/ServerboundChatPacket;Lnet/minecraft/network/chat/LastSeenMessages;)Lnet/minecraft/network/chat/PlayerChatMessage;",
            "m_247340_(Lnet/minecraft/network/protocol/game/ServerboundChatPacket;Lnet/minecraft/network/chat/LastSeenMessages;)Lnet/minecraft/network/chat/PlayerChatMessage;"
    }, at = @At("RETURN"), require = 1, allow = 1)
    private void utopia$validated(ServerboundChatPacket packet, LastSeenMessages lastSeen,
                                  CallbackInfoReturnable<PlayerChatMessage> cir) {
        // Forge's chat decorator and vanilla filter retain this exact signed body instance.
        var player=((ServerGamePacketListenerImpl)(Object)this).player;
        utopia$routes.validated(ChatNetwork.key(packet), cir.getReturnValue().signedBody(), System.nanoTime(),
                !player.server.isSameThread() || !PersistenceRuntime.sessionReady(player));
    }

    @Group(name = "utopiaChatDispatch", min = 1, max = 1)
    @Redirect(method = "broadcastChatMessage(Lnet/minecraft/network/chat/PlayerChatMessage;)V", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/players/PlayerList;broadcastChatMessage(Lnet/minecraft/network/chat/PlayerChatMessage;Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/network/chat/ChatType$Bound;)V"))
    private void utopia$dispatchDev(PlayerList list, PlayerChatMessage message, ServerPlayer sender, ChatType.Bound bound) {
        ChatMode route=utopia$routes.consume(message.signedBody());
        if(route!=null)ChatService.broadcast(list, message, sender, bound, route);
    }
    @Group(name = "utopiaChatDispatch", min = 1, max = 1)
    @Redirect(method = "m_243086_(Lnet/minecraft/network/chat/PlayerChatMessage;)V", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/players/PlayerList;m_243049_(Lnet/minecraft/network/chat/PlayerChatMessage;Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/network/chat/ChatType$Bound;)V"))
    private void utopia$dispatchSrg(PlayerList list, PlayerChatMessage message, ServerPlayer sender, ChatType.Bound bound) {
        ChatMode route=utopia$routes.consume(message.signedBody());
        if(route!=null)ChatService.broadcast(list, message, sender, bound, route);
    }
}
