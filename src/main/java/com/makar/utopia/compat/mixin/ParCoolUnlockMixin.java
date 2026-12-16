package com.makar.utopia.compat.mixin;

import com.makar.utopia.compat.ParCoolCompat;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets="com.alrex.parcool.common.action.ActionCapabilities",remap=false)
abstract class ParCoolUnlockMixin {
    @Inject(method="unlock",at=@At("HEAD"),cancellable=true,remap=false)
    private void utopia$useTrainer(ServerPlayer player,@Coerce Object action,CallbackInfo callback) {
        if (ParCoolCompat.managed(action)) callback.cancel();
    }
}
