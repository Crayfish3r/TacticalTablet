package com.makar.utopia.client;

import com.makar.utopia.Utopia;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** The item uses builtin/entity directly; no legacy model wrappers or mode switch. */
@Mod.EventBusSubscriber(modid = Utopia.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class TabletPrototypeResources {
    private TabletPrototypeResources() { }
    static net.minecraft.client.renderer.ShaderInstance fog;

    @SubscribeEvent public static void shaders(net.minecraftforge.client.event.RegisterShadersEvent event)
            throws java.io.IOException {
        event.registerShader(new net.minecraft.client.renderer.ShaderInstance(event.getResourceProvider(),
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(Utopia.MOD_ID,"tablet_fog"),
                com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_TEX), shader -> fog=shader);
    }
    @SubscribeEvent public static void reload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(TabletPrototypeModel.INSTANCE);
    }
}
