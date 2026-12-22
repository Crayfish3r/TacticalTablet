package com.makar.utopia.compat.mixin.darkness;

import com.makar.utopia.darkness.DarknessClient;
import com.makar.utopia.darkness.DarknessSettings;
import net.minecraft.client.renderer.LightTexture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = LightTexture.class, remap = false)
abstract class LightTextureMixin {
    @Shadow(aliases = "f_109873_") private boolean updateLightTexture;
    @Unique private DarknessSettings utopia$lighting;
    @Unique private float utopia$skyFactor;

    @Inject(method = {"updateLightTexture(F)V", "m_109881_(F)V"}, at = @At("HEAD"))
    private void utopia$prepare(float partialTick, CallbackInfo ci) {
        var received = DarknessClient.activeSettings();
        if (utopia$lighting != received) {
            utopia$lighting = received;
            updateLightTexture = true;
        }
        if (updateLightTexture && received != null) utopia$skyFactor = DarknessClient.skyFactor(partialTick);
    }

    // Forge 1.20.1 writes block light on X and sky light on Y. Only change the packed colour.
    @Group(name = "utopiaDarkness", min = 1, max = 1)
    @ModifyArg(method = "updateLightTexture(F)V", index = 2, require = 0,
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/NativeImage;setPixelRGBA(III)V"))
    private int utopia$colorDev(int block, int sky, int color) {
        return DarknessClient.shade(utopia$lighting, utopia$skyFactor, block, sky, color);
    }

    @Group(name = "utopiaDarkness", min = 1, max = 1)
    @ModifyArg(method = "m_109881_(F)V", index = 2, require = 0,
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/NativeImage;m_84988_(III)V"))
    private int utopia$colorSrg(int block, int sky, int color) {
        return DarknessClient.shade(utopia$lighting, utopia$skyFactor, block, sky, color);
    }
}
