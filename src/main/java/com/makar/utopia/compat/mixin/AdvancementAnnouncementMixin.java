package com.makar.utopia.compat.mixin;

import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.DisplayInfo;
import net.minecraft.server.PlayerAdvancements;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Only the chat decision, after granting rewards. This project has no Mixin refmap.
 * The two selectors cover official development names and Forge's production SRG names. */
@Mixin(value = PlayerAdvancements.class, remap = false)
abstract class AdvancementAnnouncementMixin {
    @Group(name = "utopiaAnnouncement", min = 1, max = 1)
    @Redirect(method = "award", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/advancements/DisplayInfo;shouldAnnounceChat()Z"))
    private boolean utopia$announceDev(DisplayInfo display, Advancement advancement, String criterion) {
        return display.shouldAnnounceChat() && !"minecraft".equals(advancement.getId().getNamespace());
    }

    @Group(name = "utopiaAnnouncement", min = 1, max = 1)
    @Redirect(method = "m_135988_", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/advancements/DisplayInfo;m_14996_()Z"))
    private boolean utopia$announceSrg(DisplayInfo display, Advancement advancement, String criterion) {
        return display.shouldAnnounceChat() && !"minecraft".equals(advancement.getId().getNamespace());
    }
}
