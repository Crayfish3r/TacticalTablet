package com.makar.utopia.shop.client;

import com.makar.utopia.Utopia;
import com.makar.utopia.shop.Shop;
import com.makar.utopia.shop.Conversation;
import com.makar.utopia.shop.DocumentItem;
import com.makar.utopia.shop.ShopMenu;
import com.makar.utopia.shop.ShopTrader;
import com.makar.utopia.shop.TrainingMenu;
import com.makar.utopia.shop.TrainingSnapshot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

@Mod.EventBusSubscriber(modid = Utopia.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ShopClient {
    // Resolve the save path on the integrated server thread. Only the string crosses threads.
    @Mod.EventBusSubscriber(modid = Utopia.MOD_ID, value = Dist.CLIENT)
    public static final class LocalWorld {
        static volatile String scope;
        public static String scope() { return scope; }

        @SubscribeEvent
        public static void start(net.minecraftforge.event.server.ServerStartingEvent event) {
            scope = "local:" + event.getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                    .toAbsolutePath().normalize();
        }

        @SubscribeEvent
        public static void stop(net.minecraftforge.event.server.ServerStoppedEvent event) {
            scope = null;
        }
    }
    private ShopClient() { }

    @SubscribeEvent
    public static void menu(FMLClientSetupEvent event) {
        event.enqueueWork(() -> {
            MenuScreens.register(Shop.MENU.get(), ShopScreen::new);
            MenuScreens.register(Shop.TRAINING_MENU.get(), TrainingScreen::new);
        });
    }

    @SubscribeEvent
    public static void particles(net.minecraftforge.client.event.RegisterParticleProvidersEvent event) {
        event.registerSpriteSet(Utopia.AIRDROP_SMOKE.get(),AirdropSmokeParticle.Provider::new);
    }

    @SubscribeEvent
    public static void renderer(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(Shop.TRADER.get(), ctx -> new Renderer(ctx, "hill_trader", true));
        event.registerEntityRenderer(Shop.MEDIC.get(), ctx -> new Renderer(ctx, "medic", false));
        event.registerEntityRenderer(Shop.DARK_TRADER.get(), ctx -> new Renderer(ctx, "dark_trader", false));
        event.registerEntityRenderer(Shop.EDIK.get(), ctx -> new Renderer(ctx, "edik", false));
    }

    public static void accept(com.makar.utopia.shop.SalePackets.Reply reply) {
        var player=Minecraft.getInstance().player;
        if (player!=null && player.containerMenu instanceof ShopMenu menu) menu.accept(reply);
    }

    public static void accept(ShopMenu.Snapshot snapshot) {
        var player = Minecraft.getInstance().player;
        if (player != null && player.containerMenu instanceof ShopMenu menu) menu.accept(snapshot);
    }

    public static void accept(TrainingSnapshot snapshot) {
        var player = Minecraft.getInstance().player;
        if (player != null && player.containerMenu instanceof TrainingMenu menu) menu.accept(snapshot);
    }

    public static void accept(Conversation.Page page) {
        if (RefugeeRadioClient.accept(page)) return;
        var player = Minecraft.getInstance().player;
        if (player != null && page.view()==Conversation.View.RADIO) {
            if (Minecraft.getInstance().screen==null && player.isAlive()) RadioScreen.open(page);
        } else if (player != null && player.containerMenu instanceof ShopMenu menu) menu.accept(page);
        else if (player != null && player.containerMenu instanceof TrainingMenu menu) menu.accept(page);
    }

    public static void accept(Conversation.Reading reading) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || !mc.player.isAlive()) return;
        if (reading.session() != null) {
            if (mc.screen instanceof ShopScreen screen && screen.getMenu().session().equals(reading.session()))
                screen.read(reading);
        } else if (mc.screen == null && (DocumentItem.matches(mc.player.getMainHandItem(), reading.id())
                || DocumentItem.matches(mc.player.getOffhandItem(), reading.id()))) {
            DocumentView.open(reading);
        }
    }

    private static final class Renderer extends MobRenderer<ShopTrader, PlayerModel<ShopTrader>> {
        private final ResourceLocation skin;

        Renderer(EntityRendererProvider.Context context, String name, boolean slim) {
            super(context, new PlayerModel<>(context.bakeLayer(slim ? ModelLayers.PLAYER_SLIM : ModelLayers.PLAYER), slim), 0.45f);
            skin = ResourceLocation.fromNamespaceAndPath(Utopia.MOD_ID, "textures/entity/" + name + ".png");
        }

        @Override
        public ResourceLocation getTextureLocation(ShopTrader trader) {
            return skin;
        }
    }
}
