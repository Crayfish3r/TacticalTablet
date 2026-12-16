package com.makar.utopia.compat.mixin;

import com.makar.utopia.compat.ParCoolCompat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets="com.alrex.parcool.common.Parkourability",remap=false)
abstract class ParCoolLearningMixin {
    @Inject(method="learned",at=@At("HEAD"),cancellable=true,remap=false)
    private void utopia$checkTraining(@Coerce Object action,CallbackInfoReturnable<Boolean> callback) {
        if (ParCoolCompat.managed(action)) callback.setReturnValue(ParCoolCompat.learned(this,action));
    }
}
