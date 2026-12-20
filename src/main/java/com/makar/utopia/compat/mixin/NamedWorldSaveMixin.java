package com.makar.utopia.compat.mixin;

import com.makar.utopia.shop.PersistenceRuntime;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Stop further ordinary full-world saves on poisoned runtime. This is not a rollback of
 * already queued chunk writes or third-party persistence; inspect a coherent copy on recovery. */
@Mixin(value=MinecraftServer.class,remap=false)
abstract class NamedWorldSaveMixin {
    @Group(name="utopiaWorldSave",min=1,max=1)
    @Inject(method="saveAllChunks(ZZZ)Z",at=@At("HEAD"),cancellable=true,require=0)
    private void utopia$worldDev(boolean silent,boolean flush,boolean force,CallbackInfoReturnable<Boolean> cir){if(!PersistenceRuntime.beforeWorldSave((MinecraftServer)(Object)this))cir.setReturnValue(false);}
    @Group(name="utopiaWorldSave",min=1,max=1)
    @Inject(method="m_129885_(ZZZ)Z",at=@At("HEAD"),cancellable=true,require=0)
    private void utopia$worldSrg(boolean silent,boolean flush,boolean force,CallbackInfoReturnable<Boolean> cir){if(!PersistenceRuntime.beforeWorldSave((MinecraftServer)(Object)this))cir.setReturnValue(false);}
}
