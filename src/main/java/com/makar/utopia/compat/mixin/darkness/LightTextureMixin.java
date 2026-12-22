package com.makar.utopia.compat.mixin.darkness;

import com.makar.utopia.darkness.DarknessClient;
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
    @Unique private final DarknessClient.Lighting utopia$lighting = new DarknessClient.Lighting();

    @Inject(method = {"updateLightTexture(F)V", "m_109881_(F)V"}, at = @At("HEAD"))
    private void utopia$prepare(float partialTick, CallbackInfo ci) {
        if (utopia$lighting.prepare(partialTick, updateLightTexture)) updateLightTexture = true;
    }

    // Forge 1.20.1 writes block light on X and sky light on Y. Only change the packed colour.
    @Group(name = "utopiaDarkness", min = 1, max = 1)
    @ModifyArg(method = "updateLightTexture(F)V", index = 2, require = 0,
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/NativeImage;setPixelRGBA(III)V"))
    private int utopia$colorDev(int block, int sky, int color) {
        return utopia$lighting.shade(block, sky, color);
    }

    @Group(name = "utopiaDarkness", min = 1, max = 1)
    @ModifyArg(method = "m_109881_(F)V", index = 2, require = 0,
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/NativeImage;m_84988_(III)V"))
    private int utopia$colorSrg(int block, int sky, int color) {
        return utopia$lighting.shade(block, sky, color);
    }
}
