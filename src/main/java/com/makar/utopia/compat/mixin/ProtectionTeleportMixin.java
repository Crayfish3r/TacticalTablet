package com.makar.utopia.compat.mixin;

import com.makar.utopia.boundary.CityBoundaries;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observe committed destinations even when multiple teleports occur between player ticks. */
@Mixin(value=ServerGamePacketListenerImpl.class,remap=false)
abstract class ProtectionTeleportMixin {
    @Inject(method={"teleport(DDDFFLjava/util/Set;)V","m_9780_(DDDFFLjava/util/Set;)V"},
            at=@At("RETURN"),require=1,allow=1)
    private void utopia$afterTeleport(CallbackInfo ci) {
        CityBoundaries.afterTeleport(((ServerGamePacketListenerImpl)(Object)this).player);
    }
}
