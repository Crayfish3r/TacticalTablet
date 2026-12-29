package com.makar.utopia.chat;

import com.makar.utopia.shop.PersistenceRuntime;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraftforge.common.util.FakePlayer;

import java.util.List;

/** One server-thread routing boundary for ordinary player chat. Vanilla retains its signed
 * message, filtering, visibility, acknowledgments, logging and rate handling. Commands and
 * independent system/tablet messages never enter this boundary. */
public final class ChatService {
    private record Scope(PlayerChatMessage message, ServerPlayer sender, ChatMode mode) {}
    private static final ThreadLocal<Scope> SCOPE = new ThreadLocal<>();
    private ChatService() {}

    public static void broadcast(PlayerList list, PlayerChatMessage message, ServerPlayer sender,
                                 ChatType.Bound bound, ChatMode mode) {
        if (sender instanceof FakePlayer || !sender.server.isSameThread()
                || list != sender.server.getPlayerList() || list.getPlayer(sender.getUUID()) != sender
                || !PersistenceRuntime.sessionReady(sender)) return;
        // Future moderation hook belongs here, before any recipient gets the message.
        // Modify only the bound display name, not signed body or decorated message content.
        var prefix = Component.literal(mode == ChatMode.GLOBAL ? "[О] " : "[Л] ")
                .withStyle(mode == ChatMode.GLOBAL ? ChatFormatting.GRAY : ChatFormatting.GREEN);
        var name = Component.empty().append(prefix).append(bound.name().copy());
        var labelled = new ChatType.Bound(bound.chatType(), name, bound.targetName());
        var previous = SCOPE.get();
        SCOPE.set(new Scope(message, sender, mode));
        try {
            list.broadcastChatMessage(message, sender, labelled);
        } finally {
            if (previous == null) SCOPE.remove(); else SCOPE.set(previous);
        }
    }

    /** Invoked at the private PlayerList broadcast recipient loop, never after transmission.
     * Only the exact scoped message/sender is filtered. Unrelated or nested broadcasts are untouched. */
    public static List<ServerPlayer> recipients(PlayerList list, PlayerChatMessage message, ServerPlayer sender) {
        var players = list.getPlayers();
        var scope = SCOPE.get();
        if (scope == null || scope.message() != message || scope.sender() != sender || scope.mode() == ChatMode.GLOBAL)
            return players;
        return players.stream().filter(p -> !p.hasDisconnected() && PersistenceRuntime.sessionReady(p)).filter(p -> p == sender || scope.mode().permits(
                p.serverLevel() == sender.serverLevel(), sender.distanceToSqr(p))).toList();
    }
}
