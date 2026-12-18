package com.makar.utopia.client.handbook;

import com.makar.utopia.Utopia;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.io.IOException;

@Mod.EventBusSubscriber(modid = Utopia.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class HandbookResources {
    private static final ResourceLocation BOOK = ResourceLocation.fromNamespaceAndPath(Utopia.MOD_ID, "handbook/ru_ru.json");
    static Handbook current = Handbook.FALLBACK;

    private HandbookResources() {}

    @SubscribeEvent public static void register(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) manager -> {
            try (var in = manager.open(BOOK)) {
                current = Handbook.read(in);
            } catch (IOException | RuntimeException error) {
                Utopia.LOGGER.warn("Cannot load {}, using the short handbook", BOOK, error);
                current = Handbook.FALLBACK;
            }
        });
    }
}
