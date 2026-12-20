package com.makar.utopia.compat.mixin;

import com.makar.utopia.shop.PersistenceRuntime;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.storage.PlayerDataStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=PlayerDataStorage.class,remap=false)
abstract class PlayerDataSaveMixin {
    @Group(name="utopiaPlayerDataSave",min=1,max=1)
    @Inject(method="save(Lnet/minecraft/world/entity/player/Player;)V",at=@At("HEAD"),cancellable=true,require=0)
    private void utopia$saveDev(Player p,CallbackInfo ci){if(!PersistenceRuntime.beforeVanillaSave(p))ci.cancel();}
    @Group(name="utopiaPlayerDataSave",min=1,max=1)
    @Inject(method="m_78433_(Lnet/minecraft/world/entity/player/Player;)V",at=@At("HEAD"),cancellable=true,require=0)
    private void utopia$saveSrg(Player p,CallbackInfo ci){if(!PersistenceRuntime.beforeVanillaSave(p))ci.cancel();}
}
