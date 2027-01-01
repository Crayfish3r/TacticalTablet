package com.makar.utopia.compat.mixin;

import com.makar.utopia.client.handbook.HandbookClient;
import net.minecraft.client.gui.screens.recipebook.RecipeBookComponent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Configured before init only on the five vanilla screens. Never writes ClientRecipeBook settings. */
@Mixin(value = RecipeBookComponent.class, remap = false)
abstract class RecipeBookMixin implements HandbookClient.BookControl {
    @Unique private boolean utopia$disabled;

    @Override public void utopia$disable() { utopia$disabled = true; }
    @Override public void utopia$enable() { utopia$disabled = false; }
    @Override public boolean utopia$isDisabled() { return utopia$disabled; }

    @Inject(method = {"isVisibleAccordingToBookData", "m_170050_"}, at = @At("HEAD"), cancellable = true)
    private void utopia$ignoreSavedState(CallbackInfoReturnable<Boolean> ci) {
        if (utopia$disabled) ci.setReturnValue(false);
    }

    @Inject(method = {"setVisible", "m_100369_"}, at = @At("HEAD"), cancellable = true)
    private void utopia$preventOpen(boolean visible, CallbackInfo ci) {
        if (utopia$disabled && visible) ci.cancel();
    }

    // Both crafting and furnace components use this renderer, even with the book closed.
    @Inject(method = {"renderGhostRecipe", "m_280128_"}, at = @At("HEAD"), cancellable = true)
    private void utopia$hideGhost(CallbackInfo ci) {
        if (utopia$disabled) ci.cancel();
    }
}
