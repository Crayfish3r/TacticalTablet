package com.makar.utopia.compat.mixin;

import com.makar.utopia.boundary.IncidentDropAccess;
import net.minecraft.world.entity.item.ItemEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Allow ordinary merges and merges from the same incident; never discard an origin on merge.
 * Official development and SRG production names; exactly one must apply. */
@Mixin(value=ItemEntity.class,remap=false)
abstract class IncidentDropMergeMixin {
    @Group(name="utopiaIncidentMerge",min=1,max=1)
    @Inject(method="tryToMerge(Lnet/minecraft/world/entity/item/ItemEntity;)V",at=@At("HEAD"),cancellable=true,require=0)
    private void utopia$mergeDev(ItemEntity other,CallbackInfo ci) {
        if (!IncidentDropAccess.mergeAllowed((ItemEntity)(Object)this,other)) ci.cancel();
    }
    @Group(name="utopiaIncidentMerge",min=1,max=1)
    @Inject(method="m_32015_(Lnet/minecraft/world/entity/item/ItemEntity;)V",at=@At("HEAD"),cancellable=true,require=0)
    private void utopia$mergeSrg(ItemEntity other,CallbackInfo ci) {
        if (!IncidentDropAccess.mergeAllowed((ItemEntity)(Object)this,other)) ci.cancel();
    }
}
