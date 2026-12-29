package com.makar.utopia.compat.mixin.chat;

import com.makar.utopia.chat.ChatService;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.objectweb.asm.Opcodes;

import java.util.List;
import java.util.function.Predicate;

/** Change the recipient iteration, not the text/filtering or network send implementation.
 * Both Forge names must resolve exactly once in their corresponding environment. */
@Mixin(value = PlayerList.class, remap = false)
abstract class ChatRecipientMixin {
    @Group(name = "utopiaChatRecipients", min = 1, max = 1)
    @Redirect(method = "broadcastChatMessage(Lnet/minecraft/network/chat/PlayerChatMessage;Ljava/util/function/Predicate;Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/network/chat/ChatType$Bound;)V", require = 0,
            at = @At(value = "FIELD", target = "Lnet/minecraft/server/players/PlayerList;players:Ljava/util/List;", opcode = Opcodes.GETFIELD))
    private List<ServerPlayer> utopia$recipientsDev(PlayerList list, PlayerChatMessage message,
            Predicate<ServerPlayer> filter, ServerPlayer sender, ChatType.Bound bound) {
        return ChatService.recipients(list, message, sender);
    }
    @Group(name = "utopiaChatRecipients", min = 1, max = 1)
    @Redirect(method = "m_245148_(Lnet/minecraft/network/chat/PlayerChatMessage;Ljava/util/function/Predicate;Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/network/chat/ChatType$Bound;)V", require = 0,
            at = @At(value = "FIELD", target = "Lnet/minecraft/server/players/PlayerList;f_11196_:Ljava/util/List;", opcode = Opcodes.GETFIELD))
    private List<ServerPlayer> utopia$recipientsSrg(PlayerList list, PlayerChatMessage message,
            Predicate<ServerPlayer> filter, ServerPlayer sender, ChatType.Bound bound) {
        return ChatService.recipients(list, message, sender);
    }
}
