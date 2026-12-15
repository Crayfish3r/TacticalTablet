package com.makar.utopia.crate.client;

import com.makar.utopia.Utopia;
import com.makar.utopia.crate.FallingCrateEntity;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = Utopia.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class FallingCrateRenderer extends EntityRenderer<FallingCrateEntity> {
    private final BlockRenderDispatcher blocks;

    public FallingCrateRenderer(EntityRendererProvider.Context context) {
        super(context);
        blocks = context.getBlockRenderDispatcher();
        shadowRadius = 0.42f;
    }

    @SubscribeEvent
    public static void register(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(Utopia.FALLING_CRATE.get(), FallingCrateRenderer::new);
    }

    @Override
    public void render(FallingCrateEntity entity, float yaw, float partialTick, PoseStack pose,
                       MultiBufferSource buffers, int light) {
        var facing = entity.crateDirection();
        var crate = (entity.isLimited() ? Utopia.LIMITED : Utopia.INDUSTRIAL_CRATE).get().defaultBlockState()
                .setValue(HorizontalDirectionalBlock.FACING, facing);

        pose.pushPose();
        pose.translate(-0.5, 0.0, -0.5);
        blocks.renderSingleBlock(crate, pose, buffers, light, OverlayTexture.NO_OVERLAY);
        pose.popPose();

        pose.pushPose();
        pose.mulPose(Axis.YP.rotationDegrees(-facing.toYRot()));
        ParachuteModel.render(pose.last(), buffers, light, entity.tickCount + partialTick, entity.isLimited());
        pose.popPose();

        super.render(entity, yaw, partialTick, pose, buffers, light);
    }

    @Override
    public ResourceLocation getTextureLocation(FallingCrateEntity entity) {
        return ParachuteModel.TEXTURE;
    }
}
