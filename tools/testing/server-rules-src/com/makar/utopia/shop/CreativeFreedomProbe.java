package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.security.CreativeFreedom;
import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ClientboundTagQueryPacket;
import net.minecraft.network.protocol.game.ServerboundBlockEntityTagQuery;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.network.protocol.game.ServerboundEntityTagQuery;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.ServerOpListEntry;
import net.minecraft.world.entity.EntityEvent;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Run in a disposable dedicated server via -Dutopia.creativeProbe=true and server-rules.init.gradle. */
public final class CreativeFreedomProbe {
    private CreativeFreedomProbe() {}

    public static void verify(ServerLevel level) throws IOException {
        var server = level.getServer();
        var players = server.getPlayerList();
        var gamerule = server.getGameRules().getRule(GameRules.RULE_REDUCEDDEBUGINFO);
        check(gamerule.get(), "dedicated protected baseline");

        var profile = new GameProfile(UUID.randomUUID(), "CreativeProbe");
        players.getOps().add(new ServerOpListEntry(profile, 2, false));
        var adminProfile = new GameProfile(UUID.randomUUID(), "AdminProbe");
        var op = login(level, profile);
        var admin = login(level, adminProfile);
        check(op.loginReduced() && admin.loginReduced(), "login packet preserves protected baseline");
        op.expectDebug();
        admin.expectDebug();

        var p = op.player;
        check(!CreativeFreedom.allowed(p), "OP2 in Survival");
        check(p.setGameMode(GameType.CREATIVE) && CreativeFreedom.allowed(p), "OP2 in Creative");
        op.expectDebug(EntityEvent.FULL_DEBUG_INFO);
        var barrel = new BlockPos(50, 80, -8);
        level.setBlockAndUpdate(barrel, Blocks.BARREL.defaultBlockState());
        op.queryTags(barrel, true);

        admin.player.setGameMode(GameType.CREATIVE);
        admin.expectDebug();
        StaffAccess.change(server.createCommandSourceStack(), adminProfile.getName(), true, "creative regression probe");
        check(StaffAccess.canRead(admin.player.createCommandSourceStack()) && !CreativeFreedom.allowed(admin.player),
                "delegated ADMIN in Creative has no vanilla exception");
        admin.expectDebug();
        admin.queryTags(barrel, false);

        var advancement = server.getAdvancements().getAdvancement(ResourceLocation.withDefaultNamespace("story/mine_stone"));
        check(advancement != null && admin.player.getAdvancements().award(advancement, "get_stone"), "vanilla advancement awarded");
        check(op.receivedAdvancement() && !admin.receivedAdvancement(), "vanilla advancement announcement recipients");

        gamerule.set(false, server);
        op.expectDebug();
        admin.expectDebug(EntityEvent.FULL_DEBUG_INFO);
        gamerule.set(true, server);
        op.expectDebug();
        admin.expectDebug(EntityEvent.REDUCED_DEBUG_INFO);

        p.teleportTo(server.getLevel(Level.NETHER), 0.5, 80, 0.5, 0, 0);
        check(p.level().dimension() == Level.NETHER, "dimension change");
        op.expectDebug();
        var listener = p.connection;
        p.wonGame = true;
        listener.handleClientCommand(new ServerboundClientCommandPacket(ServerboundClientCommandPacket.Action.PERFORM_RESPAWN));
        check(listener.player != p, "respawn replaced the server player");
        p = listener.player;
        op = new Session(p, op.channel);
        check(CreativeFreedom.allowed(p), "Creative permissions after respawn");
        op.expectDebug();

        players.deop(profile);
        check(!CreativeFreedom.allowed(p), "operator revoked");
        op.expectDebug(EntityEvent.REDUCED_DEBUG_INFO);
        op.queryTags(barrel, false);
        players.op(profile);
        check(server.getProfilePermissions(profile) == 4 && CreativeFreedom.allowed(p), "OP4 grant");
        op.expectDebug(EntityEvent.FULL_DEBUG_INFO);

        p.setGameMode(GameType.SURVIVAL);
        op.expectDebug(EntityEvent.REDUCED_DEBUG_INFO);
        level.setBlockAndUpdate(barrel, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(barrel.below(), Blocks.STONE.defaultBlockState());
        p.teleportTo(level, barrel.getX() + 0.5, barrel.getY(), barrel.getZ() + 0.5, 0, 0);
        p.setOnGround(true);
        admin.player.teleportTo(level, barrel.getX() + 3.5, barrel.getY(), barrel.getZ() + 0.5, 0, 0);
        StaffMode.begin(p.createCommandSourceStack(), admin.player);
        check(StaffMode.active(p) && p.isSpectator() && !CreativeFreedom.allowed(p), "OP4 in StaffMode");
        p.setGameMode(GameType.CREATIVE);
        check(StaffMode.active(p) && !CreativeFreedom.allowed(p), "StaffMode denies full debug even if Creative is forced");
        op.expectDebug();
        check(StaffMode.finish(p, "CREATIVE_PROBE"), "StaffMode return");
        op.expectDebug();
        p.setGameMode(GameType.CREATIVE);
        op.expectDebug(EntityEvent.FULL_DEBUG_INFO);
        players.deop(profile);
        op.expectDebug(EntityEvent.REDUCED_DEBUG_INFO);
        players.remove(p);
        op.channel.finishAndReleaseAll();

        op = login(level, profile);
        check(op.loginReduced() && !CreativeFreedom.allowed(op.player), "reconnect after OP revocation");
        op.expectDebug();
        players.remove(op.player);
        op.channel.finishAndReleaseAll();

        StaffAccess.change(server.createCommandSourceStack(), adminProfile.getName(), false, "creative regression probe");
        players.op(adminProfile);
        admin.expectDebug(EntityEvent.FULL_DEBUG_INFO);
        players.remove(admin.player);
        admin.channel.finishAndReleaseAll();

        admin = login(level, adminProfile);
        check(admin.loginReduced() && CreativeFreedom.allowed(admin.player), "OP4 reconnect in saved Creative");
        admin.expectDebug(EntityEvent.FULL_DEBUG_INFO);
        players.deop(adminProfile);
        admin.expectDebug(EntityEvent.REDUCED_DEBUG_INFO);
        players.remove(admin.player);
        admin.channel.finishAndReleaseAll();
        Utopia.LOGGER.info("CREATIVE_FREEDOM_PROBE PASSED");
    }

    private static Session login(ServerLevel level, GameProfile profile) {
        var server = level.getServer();
        var player = new ServerPlayer(server, level, profile);
        var connection = new Connection(PacketFlow.SERVERBOUND);
        var channel = new EmbeddedChannel(connection);
        connection.setProtocol(ConnectionProtocol.PLAY);
        server.getPlayerList().placeNewPlayer(connection, player);
        check(server.getPlayerList().getPlayer(profile.getId()) == player && PlayerWallet.ready(player),
                "normal admission for " + profile.getName());
        return new Session(player, channel);
    }

    private record Session(ServerPlayer player, EmbeddedChannel channel) {
        boolean loginReduced() {
            // Login precedes permission and debug updates. Leave them queued for assertions.
            for (Object packet; (packet = channel.readOutbound()) != null;) {
                if (packet instanceof ClientboundLoginPacket login) return login.reducedDebugInfo();
            }
            throw new AssertionError("vanilla login packet missing");
        }

        void expectDebug(Byte... expected) {
            var actual = new ArrayList<Byte>();
            for (Object packet : drain()) {
                if (packet instanceof ClientboundEntityEventPacket e
                        && (e.getEventId() == EntityEvent.REDUCED_DEBUG_INFO || e.getEventId() == EntityEvent.FULL_DEBUG_INFO)) {
                    actual.add(e.getEventId());
                }
            }
            check(actual.equals(List.of(expected)), "debug status for " + player.getGameProfile().getName()
                    + ": expected " + List.of(expected) + ", got " + actual);
        }

        void queryTags(BlockPos barrel, boolean allowed) {
            player.connection.handleEntityTagQuery(new ServerboundEntityTagQuery(10, player.getId()));
            check(drain().stream().anyMatch(ClientboundTagQueryPacket.class::isInstance) == allowed, "vanilla entity NBT authorization");
            // After teleport and respawn the original barrel may be in a different dimension.
            if (player.level().dimension() == Level.OVERWORLD) {
                player.connection.handleBlockEntityTagQuery(new ServerboundBlockEntityTagQuery(11, barrel));
                check(drain().stream().anyMatch(ClientboundTagQueryPacket.class::isInstance) == allowed, "vanilla block NBT authorization");
            }
        }

        boolean receivedAdvancement() {
            return drain().stream().anyMatch(packet -> packet instanceof ClientboundSystemChatPacket chat
                    && chat.content().getContents() instanceof TranslatableContents text
                    && text.getKey().startsWith("chat.type.advancement."));
        }

        private List<Object> drain() {
            var packets = new ArrayList<>();
            for (Object packet; (packet = channel.readOutbound()) != null;) packets.add(packet);
            return packets;
        }
    }

    private static void check(boolean condition, String scenario) {
        if (!condition) throw new AssertionError(scenario);
    }
}
