package com.makar.utopia.compat.mixin;

import com.makar.utopia.security.CreativeFreedom;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.EntityEvent;
import net.minecraft.world.level.GameRules;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Reconcile the vanilla client flag on its connection, which survives player replacement. */
@Mixin(value = ServerGamePacketListenerImpl.class, remap = false)
abstract class CreativeDebugInfoMixin implements CreativeFreedom.DebugConnection {
    @Unique private byte utopia$debugInfoSent;
    @Unique private boolean utopia$debugLoginComplete;

    @Override
    public void utopia$finishDebugLogin() {
        if (utopia$debugInfoSent == 0) return;
        utopia$debugLoginComplete = true;
        var listener = (ServerGamePacketListenerImpl)(Object)this;
        byte effective = utopia$effectiveDebugInfo(listener.player);
        if (effective != utopia$debugInfoSent) listener.send(new ClientboundEntityEventPacket(listener.player, effective));
    }

    @Group(name = "utopiaCreativeDebug", min = 1, max = 1)
    @Redirect(method = "send(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketSendListener;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/network/Connection;send(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketSendListener;)V"),
            require = 0)
    private void utopia$sendDev(Connection connection, Packet<?> packet, PacketSendListener callback) {
        utopia$send(connection, packet, callback);
    }

    @Group(name = "utopiaCreativeDebug", min = 1, max = 1)
    @Redirect(method = "m_243119_(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketSendListener;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/network/Connection;m_243124_(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketSendListener;)V"),
            require = 0)
    private void utopia$sendSrg(Connection connection, Packet<?> packet, PacketSendListener callback) {
        utopia$send(connection, packet, callback);
    }

    @Unique
    private void utopia$send(Connection connection, Packet<?> packet, PacketSendListener callback) {
        byte event = packet instanceof ClientboundEntityEventPacket entityEvent ? entityEvent.getEventId() : 0;
        boolean debug = event == EntityEvent.REDUCED_DEBUG_INFO || event == EntityEvent.FULL_DEBUG_INFO;
        boolean permissions = event >= EntityEvent.PERMISSION_LEVEL_ALL && event <= EntityEvent.PERMISSION_LEVEL_OWNERS;
        boolean gameMode = packet instanceof ClientboundGameEventPacket gameEvent
                && gameEvent.getEvent() == ClientboundGameEventPacket.CHANGE_GAME_MODE;
        if (!debug && !permissions && !gameMode && !(packet instanceof ClientboundRespawnPacket)
                && !(packet instanceof ClientboundLoginPacket)) {
            connection.send(packet, callback);
            return;
        }

        var player = ((ServerGamePacketListenerImpl)(Object)this).player;
        if (!player.server.isSameThread()) {
            connection.send(packet, callback);
            return;
        }

        if (packet instanceof ClientboundLoginPacket login) {
            connection.send(packet, callback);
            utopia$debugInfoSent = login.reducedDebugInfo() ? EntityEvent.REDUCED_DEBUG_INFO : EntityEvent.FULL_DEBUG_INFO;
            return;
        }

        // The gamerule callback sends 22/23 to each player about that same player.
        boolean ownDebug = debug && ((ClientboundEntityEventPacket)packet).getEntity(player.level()) == player;
        if (!ownDebug) connection.send(packet, callback);
        if (utopia$debugInfoSent == 0 || debug && !ownDebug) return;

        byte effective = utopia$effectiveDebugInfo(player);
        if (effective != utopia$debugInfoSent || ownDebug && callback != null) {
            connection.send(new ClientboundEntityEventPacket(player, effective), ownDebug ? callback : null);
            utopia$debugInfoSent = effective;
        }
    }

    @Unique
    private byte utopia$effectiveDebugInfo(ServerPlayer player) {
        boolean reduced = player.server.getGameRules().getBoolean(GameRules.RULE_REDUCEDDEBUGINFO)
                && !(utopia$debugLoginComplete && CreativeFreedom.allowed(player));
        return reduced ? EntityEvent.REDUCED_DEBUG_INFO : EntityEvent.FULL_DEBUG_INFO;
    }
}
