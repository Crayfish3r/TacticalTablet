package com.makar.utopia.crate.client;

import com.makar.utopia.Utopia;
import com.makar.utopia.crate.DeathCrateEntity;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = Utopia.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class DeathCrateRenderer extends EntityRenderer<DeathCrateEntity> {
    private final EntityRendererProvider.Context context;

    private DeathCrateRenderer(EntityRendererProvider.Context context) {
        super(context);
        this.context = context;
    }

    @SubscribeEvent public static void register(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(Utopia.DEATH_CRATE.get(), DeathCrateRenderer::new);
    }

    @Override public void render(DeathCrateEntity crate, float yaw, float delta, PoseStack pose,
                                 MultiBufferSource buffers, int light) {
        pose.pushPose();
        pose.translate(-0.5, 0, -1);
        context.getBlockRenderDispatcher().renderSingleBlock(Utopia.DEATH_CRATE_MODEL.get().defaultBlockState(), pose,
                buffers, light, OverlayTexture.NO_OVERLAY);
        pose.popPose();
    }

    @Override public ResourceLocation getTextureLocation(DeathCrateEntity crate) {
        return TextureAtlas.LOCATION_BLOCKS;
    }
}
