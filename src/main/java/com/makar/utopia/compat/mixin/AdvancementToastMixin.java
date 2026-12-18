package com.makar.utopia.compat.mixin;

import com.makar.utopia.client.handbook.HandbookClient;
import net.minecraft.advancements.Advancement;
import net.minecraft.client.gui.components.toasts.AdvancementToast;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = AdvancementToast.class, remap = false)
abstract class AdvancementToastMixin implements HandbookClient.AdvancementNotice {
    @Unique private boolean utopia$vanilla;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void utopia$rememberNamespace(Advancement advancement, CallbackInfo ci) {
        utopia$vanilla = "minecraft".equals(advancement.getId().getNamespace());
    }

    @Override public boolean utopia$isVanilla() { return utopia$vanilla; }
}
