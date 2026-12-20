package com.makar.utopia.compat.mixin;

import com.makar.utopia.shop.PersistenceRuntime;
import com.mojang.authlib.GameProfile;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import java.net.SocketAddress;

@Mixin(value=PlayerList.class,remap=false)
abstract class NamedLoginMixin {
    @Group(name="utopiaNamedLogin",min=1,max=1)
    @Inject(method="canPlayerLogin(Ljava/net/SocketAddress;Lcom/mojang/authlib/GameProfile;)Lnet/minecraft/network/chat/Component;",at=@At("HEAD"),cancellable=true,require=0)
    private void utopia$loginDev(SocketAddress address,GameProfile profile,CallbackInfoReturnable<Component> cir){if(!PersistenceRuntime.permits(profile))cir.setReturnValue(Component.literal("Utopia: конфликт имени или идентификатора"));}
    @Group(name="utopiaNamedLogin",min=1,max=1)
    @Inject(method="m_6418_(Ljava/net/SocketAddress;Lcom/mojang/authlib/GameProfile;)Lnet/minecraft/network/chat/Component;",at=@At("HEAD"),cancellable=true,require=0)
    private void utopia$loginSrg(SocketAddress address,GameProfile profile,CallbackInfoReturnable<Component> cir){if(!PersistenceRuntime.permits(profile))cir.setReturnValue(Component.literal("Utopia: конфликт имени или идентификатора"));}
    @Group(name="utopiaNamedPlace",min=1,max=1)
    @Inject(method="placeNewPlayer(Lnet/minecraft/network/Connection;Lnet/minecraft/server/level/ServerPlayer;)V",at=@At("HEAD"),cancellable=true,require=0)
    private void utopia$placeDev(Connection connection,ServerPlayer p,CallbackInfo ci){if(!PersistenceRuntime.beforePlace(p)){connection.disconnect(Component.literal("Utopia: профиль или сохранение недоступны"));ci.cancel();}}
    @Group(name="utopiaNamedPlace",min=1,max=1)
    @Inject(method="m_11261_(Lnet/minecraft/network/Connection;Lnet/minecraft/server/level/ServerPlayer;)V",at=@At("HEAD"),cancellable=true,require=0)
    private void utopia$placeSrg(Connection connection,ServerPlayer p,CallbackInfo ci){if(!PersistenceRuntime.beforePlace(p)){connection.disconnect(Component.literal("Utopia: профиль или сохранение недоступны"));ci.cancel();}}
}
