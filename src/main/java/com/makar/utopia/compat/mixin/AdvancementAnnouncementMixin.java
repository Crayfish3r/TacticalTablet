package com.makar.utopia.compat.mixin;

import com.makar.utopia.security.CreativeFreedom;
import net.minecraft.advancements.Advancement;
import net.minecraft.network.chat.Component;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Only the chat recipients, after vanilla checks the gamerule and grants rewards.
 * The two selectors cover official development names and Forge's production SRG names. */
@Mixin(value = PlayerAdvancements.class, remap = false)
abstract class AdvancementAnnouncementMixin {
    @Group(name = "utopiaAnnouncement", min = 1, max = 1)
    @Redirect(method = "award", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/players/PlayerList;broadcastSystemMessage(Lnet/minecraft/network/chat/Component;Z)V"))
    private void utopia$announceDev(PlayerList players, Component message, boolean overlay, Advancement advancement, String criterion) {
        utopia$announce(players, message, overlay, advancement);
    }

    @Group(name = "utopiaAnnouncement", min = 1, max = 1)
    @Redirect(method = "m_135988_", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/players/PlayerList;m_240416_(Lnet/minecraft/network/chat/Component;Z)V"))
    private void utopia$announceSrg(PlayerList players, Component message, boolean overlay, Advancement advancement, String criterion) {
        utopia$announce(players, message, overlay, advancement);
    }

    @Unique
    private void utopia$announce(PlayerList players, Component message, boolean overlay, Advancement advancement) {
        if (!"minecraft".equals(advancement.getId().getNamespace())) {
            players.broadcastSystemMessage(message, overlay);
            return;
        }
        for (var player : players.getPlayers()) {
            if (CreativeFreedom.allowed(player)) player.sendSystemMessage(message, overlay);
        }
    }
}
