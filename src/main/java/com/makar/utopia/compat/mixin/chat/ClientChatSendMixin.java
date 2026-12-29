package com.makar.utopia.compat.mixin.chat;

import com.makar.utopia.chat.ChatNetwork;
import com.makar.utopia.client.chat.ChatModeWidget;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundChatPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Before the signed packet, never alter its contents or a command packet. */
@Mixin(value = ClientPacketListener.class, remap = false)
abstract class ClientChatSendMixin {
    @Inject(method = {"send(Lnet/minecraft/network/protocol/Packet;)V", "m_104955_(Lnet/minecraft/network/protocol/Packet;)V"},
            at = @At("HEAD"), require = 1, allow = 1)
    private void utopia$markChat(Packet<?> packet, CallbackInfo ci) {
        if (!(packet instanceof ServerboundChatPacket chat)) return;
        var listener = (ClientPacketListener)(Object)this;
        if (ChatModeWidget.global(listener)) ChatNetwork.markGlobal(listener.getConnection(), chat);
    }
}
