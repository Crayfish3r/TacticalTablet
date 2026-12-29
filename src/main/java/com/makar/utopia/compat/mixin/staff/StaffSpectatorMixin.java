package com.makar.utopia.compat.mixin.staff;

import com.makar.utopia.shop.StaffMode;
import net.minecraft.network.protocol.game.ServerboundTeleportToEntityPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Deny the vanilla spectator menu and camera retarget packets for managed observation only.
 * First invocation may be on Netty; only cancel on the Minecraft server thread after reschedule. */
@Mixin(value=ServerGamePacketListenerImpl.class,remap=false)
abstract class StaffSpectatorMixin {
    @Unique private boolean utopia$watching(){
        return StaffMode.active(((ServerGamePacketListenerImpl)(Object)this).player);
    }
    @Group(name="utopiaStaffTeleport",min=1,max=1)
    @Inject(method="handleTeleportToEntityPacket(Lnet/minecraft/network/protocol/game/ServerboundTeleportToEntityPacket;)V",at=@At("HEAD"),cancellable=true,require=0)
    private void utopia$teleportDev(ServerboundTeleportToEntityPacket packet,CallbackInfo ci){if(utopia$watching())ci.cancel();}
    @Group(name="utopiaStaffTeleport",min=1,max=1)
    @Inject(method="m_6936_(Lnet/minecraft/network/protocol/game/ServerboundTeleportToEntityPacket;)V",at=@At("HEAD"),cancellable=true,require=0)
    private void utopia$teleportSrg(ServerboundTeleportToEntityPacket packet,CallbackInfo ci){if(utopia$watching())ci.cancel();}
    @Group(name="utopiaStaffInteract",min=1,max=1)
    @Inject(method="handleInteract(Lnet/minecraft/network/protocol/game/ServerboundInteractPacket;)V",at=@At("HEAD"),cancellable=true,require=0)
    private void utopia$interactDev(ServerboundInteractPacket packet,CallbackInfo ci){if(utopia$watching())ci.cancel();}
    @Group(name="utopiaStaffInteract",min=1,max=1)
    @Inject(method="m_6946_(Lnet/minecraft/network/protocol/game/ServerboundInteractPacket;)V",at=@At("HEAD"),cancellable=true,require=0)
    private void utopia$interactSrg(ServerboundInteractPacket packet,CallbackInfo ci){if(utopia$watching())ci.cancel();}
    @Unique private void utopia$denyUse(int sequence,CallbackInfo ci){
        var listener=(ServerGamePacketListenerImpl)(Object)this;
        if(utopia$watching()){listener.ackBlockChangesUpTo(sequence);ci.cancel();}
    }
    @Group(name="utopiaStaffUseOn",min=1,max=1)
    @Inject(method="handleUseItemOn(Lnet/minecraft/network/protocol/game/ServerboundUseItemOnPacket;)V",at=@At("HEAD"),cancellable=true,require=0)
    private void utopia$useOnDev(ServerboundUseItemOnPacket packet,CallbackInfo ci){utopia$denyUse(packet.getSequence(),ci);}
    @Group(name="utopiaStaffUseOn",min=1,max=1)
    @Inject(method="m_6371_(Lnet/minecraft/network/protocol/game/ServerboundUseItemOnPacket;)V",at=@At("HEAD"),cancellable=true,require=0)
    private void utopia$useOnSrg(ServerboundUseItemOnPacket packet,CallbackInfo ci){utopia$denyUse(packet.getSequence(),ci);}
    @Group(name="utopiaStaffUse",min=1,max=1)
    @Inject(method="handleUseItem(Lnet/minecraft/network/protocol/game/ServerboundUseItemPacket;)V",at=@At("HEAD"),cancellable=true,require=0)
    private void utopia$useDev(ServerboundUseItemPacket packet,CallbackInfo ci){utopia$denyUse(packet.getSequence(),ci);}
    @Group(name="utopiaStaffUse",min=1,max=1)
    @Inject(method="m_5760_(Lnet/minecraft/network/protocol/game/ServerboundUseItemPacket;)V",at=@At("HEAD"),cancellable=true,require=0)
    private void utopia$useSrg(ServerboundUseItemPacket packet,CallbackInfo ci){utopia$denyUse(packet.getSequence(),ci);}
}
